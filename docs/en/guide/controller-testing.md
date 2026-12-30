---
description: Check route matching, parameter binding, and streaming responses with ControllerTestClient
---

# Test a controller without starting a server

To check route matching, argument binding, and responses of a controller without opening a port, add the [test dependencies](./testing#test-dependencies) and pass controller instances to `ControllerTestClient`. You can supply test doubles in the controller constructors.

`ControllerTestClient` does not apply filters, interceptors, access policies, or `@ControllerAdvice`. To check these features or the WebSocket handshake, [start the app with `@VaxcerTest`](./testing).

## Check a response

Use `get`, `post`, or `request` for buffered responses. For a streaming response, use `exchange` to check the status and headers before you read the body. This example checks a JSON response, then reads one event from a stream that does not end.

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

`first()` stops collection after the first event. `sseEvents` joins an event that spans several chunks. `limit` is the maximum number of bytes in one event.

To read at most `n` chunks from a byte stream, use `stream.take(n).toList()`. A chunk can contain only part of an event.

The request timeout applies only to the handler call, not to stream collection. If the stream can stall, wrap the collection in `withTimeout`.

## Validate controller parameters

To test parameter validation too, add [Hibernate Validator](./validation) to the test classpath, create a validator, and pass it to the client. This test sends account ID `0` to [`OrderController`](./validation#validate-path-and-query-parameters) and checks for HTTP 400 and the error field `id`. The client does not close the validator, so close it with `use`.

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

To call [`@ApiVersion`](./controllers#api-versioning) handlers, pass an `ApiVersionConfig` with the values of your app's `vaxcer.server.api-version`. A request with the version header calls the handler of that version. Run this code in a coroutine, for example in `runBlocking`.

```kotlin
import org.vaxcer.web.routing.ApiVersionConfig

val client = ControllerTestClient(OrderController(), apiVersion = ApiVersionConfig(header = "API-Version"))
client.get("/orders/1") { header("API-Version", "1") }.expectStatus(200)
```
