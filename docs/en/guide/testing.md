---
description: Check HTTP responses with vaxcer-test, test forms, files, cookies, and WebSocket, and register test Vaxels
---

# Testing

Add `vaxcer-test` to use `TestClient` and the `@VaxcerTest` extension. To run the tests with Gradle, enable JUnit Platform and add the Jupiter engine and platform launcher to the test runtime. `vaxcer-test` supplies the JUnit API and its version constraints.

```kotlin
dependencies {
    testImplementation("io.github.vaxcer:vaxcer-test:1.5.0")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
```

## Test a controller without starting the server {#controller}

Pass the controller instances to `ControllerTestClient`. Supply test doubles in their constructors. The client uses the framework router and argument binding. It does not scan packages, run workers, install application filters or open a port.

If the controller uses constraints such as `@Positive` or `@Min`, pass a Jakarta Validation `Validator` with `ControllerTestClient(controller, validator = factory.validator)`. Close the `ValidatorFactory` you created when the test finishes.

To call [`@ApiVersion`](./controllers#api-versioning) handlers, create the client with the values of the application settings, such as `ControllerTestClient(controller, apiVersion = ApiVersionConfig(header = "API-Version"))`, and add `header("API-Version", "2")` to the request.

Use `get`, `post`, or `request` for buffered responses. For a streaming response, use `exchange` to get the status and headers before collecting the body. This example reads one event from a continuous stream.

```kotlin
import io.vaxcer.test.ControllerTestClient
import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PathVariable
import io.vaxcer.web.annotation.RequestParam
import io.vaxcer.web.client.sseEvents
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.ServerSentEvent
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

## @VaxcerTest

By default, `@VaxcerTest` starts your app on an available port on `127.0.0.1`. Declare the `TestClient` and any Vaxels you need as constructor parameters on the test class.

```kotlin
@VaxcerTest(App::class, properties = ["feature.beta=true"], profiles = ["test"])
class UserApiTest(private val client: TestClient, private val users: UserRepository) {
    @Test
    fun `create and retrieve a user`() {
        val id = client.post("/users", CreateUser("kim"))
            .expectStatus(201)
            .expectJson("/name", "kim")
            .body<User>().id

        client.get("/users/$id").expectStatus(200).expectJson("/id", id)
    }
}
```

- `@VaxcerTest` applies profiles in declaration order. With `profiles = ["staging", "local"]`, `local` takes precedence for keys defined in both profiles.
- Test classes with the same `application`, `properties`, `profiles`, and `configurer` share one application. A different profile order starts a separate application. Applications shut down after the test run.
- The container looks up Vaxels by parameter type. When several Vaxels match, it uses the container's selection rules, including the parameter name.
- If several test classes share a configuration, annotate a common base class.

## TestClient

| Purpose | API |
|---|---|
| Send a request | `get`, `delete`, `head`, `post(path, body)`, `put`, `patch`, `request(method, path, body)` |
| Configure a request | `{ header(name, value); query(name, value); bearer(token); cookie(name, value); rawBody = "..."; body(bytes, contentType); form(...); multipart { ... }; timeout = ... }` |
| Check a response | `expectStatus(201)`, `expectHeader(name, value)`, `expectCookie(name, value)`, `expectJson("/a/0/b", value)`, `expectBody(value)` |
| Read a value | `status`, `body` (string), `bytes` (byte array), `json` (`JsonNode`), `body<T>()`, `header(name)`, `cookies` (names and values from `Set-Cookie`) |

Values passed as `body` are sent as JSON. To send another format such as NDJSON, assign a string to `rawBody` as shown in the example.

`expectJson` checks the value at a JSON Pointer. Numeric values compare by value across numeric types. On failure, `AssertionFailedError` reports the expected and actual values.

```kotlin
client.post("/events") {
    header("Content-Type", "application/x-ndjson")
    rawBody = "{\"name\":\"a\"}\n{\"name\":\"b\"}"
}.expectStatus(200)
```

## Forms, files, and cookies

`form` builds an `application/x-www-form-urlencoded` body, and `multipart` builds a `multipart/form-data` body. `cookie` adds a value to the `Cookie` header. [Handle forms and file uploads](./forms-and-uploads)

```kotlin
client.post("/login") { form("user" to "kim", "password" to "secret") }
    .expectStatus(200)
    .expectCookie("session", "abc")

client.post("/avatars") {
    cookie("session", "abc")
    multipart {
        field("userId", "1")
        file("file", "avatar.png", pngBytes, "image/png")
    }
}.expectStatus(200)
```

Without a `contentType`, `file` uses `application/octet-stream`. `cookies` holds names and values only, without attributes such as `Path` or `Max-Age`.

## WebSocket

`webSocket(path)` waits for the handshake and returns a `TestWebSocket`. The following check uses the [echo route](./websocket), which sends back the text it receives. `use` closes the connection after the check.

```kotlin
client.webSocket("/echo").use { socket ->
    socket.send("hi")
    assertEquals("hi", socket.receiveText())
}
```

| API | Behavior |
|---|---|
| `send(text)`, `send(bytes)` | Sends a text or binary message |
| `receiveText()`, `receiveBinary()` | Waits for the next message. Joins fragments into one message. Fails if the message has the other type |
| `awaitClose()` | Expects the next event to be a close frame and returns its code. Fails if a message arrives first |
| `close()` | Closes with `1000` and waits for the server's close frame |

Set handshake headers and the wait time (default 5 seconds) with `webSocket(path, headers, timeout)`. If no message arrives in time, the call fails with `AssertionFailedError`.

## Replace a Vaxel

To keep tests from calling a payment service, replace `PaymentGateway` with a test implementation in a `VaxcerTestConfigurer`. Set `configurer` on the test classes that need this configuration.

```kotlin
class FakePayments : VaxcerTestConfigurer {
    override fun configure(builder: VaxcerBuilder) {
        builder.vaxels { replace(PaymentGateway::class, FakePaymentGateway()) }
    }
}

@VaxcerTest(App::class, configurer = FakePayments::class)
class CheckoutTest(private val client: TestClient)
```

## Manage the application lifecycle

Call `startTestApplication` to start the app from test code. Wrap the assertions in `use` so the app closes even if an assertion fails.

```kotlin
startTestApplication<App> { properties("feature.beta" to true) }.use { app ->
    app.client.get("/health").expectStatus(200)
    val repo = app.vaxel<UserRepository>()
}
```

To test workers, call `startTestApplication<App> { mode = ApplicationMode.WORKER }`. Use `app.vaxel<T>()` to access services. Leaving the `use` block stops the workers. In worker mode, accessing `app.client` or `app.port` throws `IllegalStateException`.
