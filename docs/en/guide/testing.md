---
description: Check HTTP responses with vaxcer-test, test forms, files, cookies, and WebSocket, and register test Vaxels
---

# Testing

<span id="controller"></span>

Use `@VaxcerTest` and `TestClient` to check HTTP responses from the app with its filters and injected services. To check only route matching, parameter binding, or a streaming response, [test the controller without a server](./controller-testing).

## Test dependencies {#test-dependencies}

Add `vaxcer-test` to the test classpath. To run JUnit tests with Gradle, enable JUnit Platform and add the Jupiter engine and platform launcher at runtime. `vaxcer-test` supplies the JUnit API and version constraints.

```kotlin
dependencies {
    testImplementation("org.vaxcer:vaxcer-test:1.5.0")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
```

## @VaxcerTest

By default, `@VaxcerTest` starts your app on an available port on `127.0.0.1`. Declare the `TestClient` and the Vaxels you need as parameters of the test class constructor or of a test function.

```kotlin
import org.vaxcer.test.TestClient
import org.vaxcer.test.VaxcerTest
import org.junit.jupiter.api.Test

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

- Values in `properties` take precedence over configuration files and environment variables.
- Profiles apply in declaration order. With `profiles = ["staging", "local"]`, `local` takes precedence for keys defined in both profiles.
- Test classes with the same `application`, `properties`, `profiles`, and `configurer` share one app. State that one class changes in a Vaxel can remain for the next class. A different profile order starts a separate app. Apps shut down after the test run.
- Vaxels are looked up by parameter type. When several Vaxels match, the selection rules of the container apply. They also compare the parameter name.
- If several test classes use the same configuration, you can annotate a common base class.

## TestClient

| Purpose | API |
|---|---|
| Send a request | `get`, `delete`, `head`, `post(path, body)`, `put`, `patch`, `request(method, path, body)` |
| Configure a request | `{ header(name, value); query(name, value); bearer(token); cookie(name, value); rawBody = "..."; body(bytes, contentType); form(...); multipart { ... }; timeout = ... }` |
| Check a response | `expectStatus(201)`, `expectHeader(name, value)`, `expectCookie(name, value)`, `expectJson("/a/0/b", value)`, `expectBody(value)` |
| Specify a JSON type (`KType`) | `body(value, type)`, `expectJson("/a/0/b", value, type)`, `expectBody(value, type)` |
| Read a value | `status`, `body` (string), `bytes` (byte array), `json` (`JsonElement`), `body<T>()`, `header(name)`, `cookies` (names and values from `Set-Cookie`) |

`TestClient` does not follow redirects and does not send cookies from a response in the next request. The request timeout is 30 seconds by default. To change it, set `timeout` to a `java.time.Duration`.

`expectJson` checks the value at a JSON Pointer. Numbers of different types pass if their values are equal. A failed check throws `AssertionFailedError` with the expected and actual values.

Values passed as `body` are sent as JSON. To send another format such as NDJSON, assign a string to `rawBody`.

```kotlin
client.post("/events") {
    header("Content-Type", "application/x-ndjson")
    rawBody = "{\"name\":\"a\"}\n{\"name\":\"b\"}"
}.expectStatus(200)
```

The client from `@VaxcerTest` or `startTestApplication` uses the [JSON codec](./json) of your app. When you construct a client yourself, pass the codec with `TestClient(baseUrl, codec)` or `ControllerTestClient(controller, codec = codec)`. Both default to `KotlinxJsonCodec()`.

If `Pet` is a sealed interface with `@Serializable`, also pass the declared type `List<Pet>`. Then each element includes its JSON type discriminator. To check a list in the `pets` field of the response, use `expectJson("/pets", pets, petListType)`.

```kotlin
import kotlin.reflect.typeOf

val pets = listOf(Cat("Ada"))
val petListType = typeOf<List<Pet>>()
client.post("/pets") { body(pets, petListType) }
    .expectBody(pets, petListType)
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

If you omit `contentType`, `file` uses `application/octet-stream`. `cookies` holds names and values only, without attributes such as `Path` or `Max-Age`.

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

Set the handshake headers and the wait time with `webSocket(path, headers, timeout)`. The wait time is 5 seconds by default. If no message arrives in this time, the call throws `AssertionFailedError`.

## Replace a Vaxel

To keep tests from calling a payment service, replace `PaymentGateway` with a test implementation in a `VaxcerTestConfigurer`. Set `configurer` on the test classes that need this configuration.

```kotlin
import org.vaxcer.VaxcerBuilder
import org.vaxcer.test.TestClient
import org.vaxcer.test.VaxcerTest
import org.vaxcer.test.VaxcerTestConfigurer

class FakePayments : VaxcerTestConfigurer {
    override fun configure(builder: VaxcerBuilder) {
        builder.vaxels { replace(PaymentGateway::class, FakePaymentGateway()) }
    }
}

@VaxcerTest(App::class, configurer = FakePayments::class)
class CheckoutTest(private val client: TestClient)
```

## Start the app from test code {#manage-the-application-lifecycle}

Call `startTestApplication` to start and stop a separate app in a test. Check responses inside `use`, so the app closes even if an assertion fails.

```kotlin
import org.vaxcer.test.startTestApplication

startTestApplication<App> { properties("feature.beta" to true) }.use { app ->
    app.client.get("/health").expectStatus(200)
    val repo = app.vaxel<UserRepository>()
}
```

To test [workers](./application-modes), call `startTestApplication<App> { mode = ApplicationMode.WORKER }` and use `app.vaxel<T>()` to look up services. Leaving the `use` block stops the workers. In worker mode, accessing `app.client` or `app.port` throws `IllegalStateException`.
