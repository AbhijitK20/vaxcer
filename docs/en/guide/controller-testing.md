---
description: Check route matching, parameter binding, and streaming responses with ControllerTestClient
---

# Test a controller without starting a server

Add [the vaxcer-test dependency](./testing#test-dependencies) and pass your controller instances to `ControllerTestClient`. Supply test doubles in their constructors. The client routes requests and binds arguments in memory. To exercise application filters or the WebSocket handshake, [start the application with `@VaxcerTest`](./testing).

## Check a response

Use `get`, `post`, or `request` for buffered responses. For a streaming response, use `exchange` to get the status and headers before collecting the body. This example reads one event from a continuous stream.

```kotlin
import org.vaxcer.test.ControllerTestClient
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.PathVariable
import org.vaxcer.web.annotation.RequestParam
import org.vaxcer.web.client.sseEvents
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.ServerSentEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking

@Controller
class PriceController(private val price: (Long) -> Int) {
    @GetMapping("/prices/{id}")
    fun total(@PathVariable id: Long, @RequestParam count: Int) =
        mapOf("total" to price(id) * count)

    @GetMapping("/updates")
    fun updates(): Flow<ServerSentEvent<String>> = flow {
        var sequence = 0
        while (true) emit(ServerSentEvent("update-${sequence++}"))
    }
}

fun main() = runBlocking {
    val client = ControllerTestClient(PriceController { 12 })
    client.get("/prices/42") { query("count", 3) }
        .expectStatus(200)
        .expectHeader("Content-Type", "application/json")
        .expectJson("/total", 36)

    val response = client.exchange(HttpMethod.GET, "/updates")
    val events = checkNotNull(response.stream).sseEvents(limit = 8192)
    println(events.first().data) // update-0
}
```

`first()` stops collection after the first event. `sseEvents` decodes events across byte chunks and limits the size of each event in bytes. For a byte stream, use `stream.take(n).toList()` to collect at most `n` chunks. A chunk can contain only part of an event. The request timeout covers the handler call. Use `withTimeout` around collection if the stream may stall.

## Validate controller parameters

Add [Hibernate Validator](./validation) to the test classpath. When testing a controller without a server, create the validator and pass it to the client. This test sends account ID `0` to [`OrderController`](./validation#validate-path-and-query-parameters) and checks for HTTP 400 and the error field `id`. The validator closes its factory at the end of the `use` block.

```kotlin
import com.example.OrderController
import org.vaxcer.test.ControllerTestClient
import org.vaxcer.web.validation.JakartaBodyValidator
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class OrderControllerTest {
    @Test
    fun rejectsZeroAccountId() {
        val validator = JakartaBodyValidator.createDefaultValidator()
        (validator as AutoCloseable).use {
            val client = ControllerTestClient(OrderController(), validator = validator)
            val response = runBlocking { client.get("/accounts/0/orders") }

            response.expectStatus(400).expectJson("/errors/0/field", "id")
        }
    }
}
```

## Call API version handlers {#api-version}

To call [`@ApiVersion`](./controllers#api-versioning) handlers, pass an `ApiVersionConfig` with the values of the application's `vaxcer.server.api-version`. A request with the version header calls the handler of that version.

```kotlin
val client = ControllerTestClient(OrderController(), apiVersion = ApiVersionConfig(header = "API-Version"))
client.get("/orders/1") { header("API-Version", "1") }.expectStatus(200)
```
