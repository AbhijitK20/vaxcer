---
description: vaxcer-test로 HTTP 응답 검증, 폼·파일·쿠키·WebSocket 테스트, 테스트용 Vaxel 등록
---

# 테스트

`TestClient`와 `@VaxcerTest`를 사용하려면 `vaxcer-test`를 추가하세요. Gradle에서 테스트를 실행하려면 JUnit Platform을 켜고 테스트 런타임에 Jupiter 엔진과 플랫폼 런처를 추가하세요. JUnit API와 버전 제약은 `vaxcer-test`에서 가져옵니다.

```kotlin
dependencies {
    testImplementation("io.github.vaxcer:vaxcer-test:1.5.0")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
```

## 서버를 시작하지 않고 컨트롤러 검사하기 {#controller}

컨트롤러를 직접 만들어 `ControllerTestClient`에 전달하세요. 생성자에 테스트 대역을 넣을 수 있습니다. 클라이언트는 프레임워크의 라우터와 인자 바인딩을 사용합니다. 패키지 스캔, 워커 시작, 앱 필터 등록과 포트 열기는 생략합니다.

컨트롤러에 `@Positive`나 `@Min`과 같은 제약이 있으면 `ControllerTestClient(controller, validator = factory.validator)`로 Jakarta Validation의 `Validator`를 전달하세요. 테스트가 끝나면 테스트에서 만든 `ValidatorFactory`를 닫으세요.

[`@ApiVersion`](./controllers#api-versioning) 핸들러를 호출하려면 앱 설정과 같은 값으로 `ControllerTestClient(controller, apiVersion = ApiVersionConfig(header = "API-Version"))`를 생성하고, 요청에 `header("API-Version", "2")`를 지정하세요.

일반 응답은 `get`, `post`, `request`로 검사하세요. 스트리밍 응답은 `exchange`로 상태와 헤더를 먼저 확인할 수 있습니다. 아래 예제는 계속 이어지는 스트림에서 이벤트 하나를 읽습니다.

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

`first()`는 이벤트 하나를 받으면 수집을 중단합니다. `sseEvents`는 여러 청크에 걸친 이벤트를 복원합니다. `limit`은 이벤트 하나의 바이트 수 제한입니다. 바이트 스트림에서 청크를 최대 `n`개 읽으려면 `stream.take(n).toList()`를 사용하세요. 청크 하나에는 이벤트의 일부만 들어 있을 수도 있습니다. 요청 제한 시간은 핸들러 호출에 적용됩니다. 스트림이 멈출 수 있다면 수집 코드를 `withTimeout`으로 감싸세요.

## @VaxcerTest

`@VaxcerTest`를 붙이면 기본으로 `127.0.0.1`의 빈 포트에서 앱을 시작합니다. 테스트에서 사용할 `TestClient`와 Vaxel을 테스트 클래스의 생성자에 선언하세요.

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

- `@VaxcerTest`는 프로필을 선언한 순서로 적용합니다. `profiles = ["staging", "local"]`이면 두 프로필에 있는 같은 키는 `local`의 값을 사용합니다.
- `application`, `properties`, `profiles`, `configurer`가 같은 테스트 클래스는 앱 하나를 공유합니다. 프로필 순서가 다르면 별도 앱을 시작합니다. 테스트 실행이 모두 끝나면 앱을 종료합니다.
- 주입할 Vaxel은 파라미터 타입으로 찾습니다. 같은 타입의 후보가 여러 개면 컨테이너의 Vaxel 선택 규칙을 따르며, 파라미터 이름도 Vaxel을 구분하는 데 사용합니다.
- 여러 테스트 클래스가 같은 설정을 쓰면 공통 부모 클래스에 어노테이션을 붙일 수 있습니다.

## TestClient

| 용도 | API |
|---|---|
| 요청 | `get`, `delete`, `head`, `post(path, body)`, `put`, `patch`, `request(method, path, body)` |
| 요청 설정 | `{ header(name, value); query(name, value); bearer(token); cookie(name, value); rawBody = "..."; body(bytes, contentType); form(...); multipart { ... }; timeout = ... }` |
| 검증 | `expectStatus(201)`, `expectHeader(name, value)`, `expectCookie(name, value)`, `expectJson("/a/0/b", value)`, `expectBody(value)` |
| 값 | `status`, `body`(문자열), `bytes`(바이트 배열), `json`(`JsonNode`), `body<T>()`, `header(name)`, `cookies`(`Set-Cookie`의 이름과 값) |

`body`로 전달한 값은 JSON으로 보냅니다. NDJSON처럼 본문 형식을 직접 지정하려면 예제처럼 `rawBody`에 문자열을 넣으세요.

`expectJson`은 JSON Pointer로 지정한 위치의 값을 검사합니다. 숫자는 타입이 달라도 값이 같으면 검사를 통과합니다. 실패하면 `AssertionFailedError`에서 기대값과 실제값을 확인하세요.

```kotlin
client.post("/events") {
    header("Content-Type", "application/x-ndjson")
    rawBody = "{\"name\":\"a\"}\n{\"name\":\"b\"}"
}.expectStatus(200)
```

## 폼, 파일, 쿠키

`form`은 `application/x-www-form-urlencoded` 본문을, `multipart`는 `multipart/form-data` 본문을 만듭니다. `cookie`는 `Cookie` 헤더에 값을 더합니다. [폼과 파일 업로드 처리](./forms-and-uploads)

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

`file`의 `contentType`을 생략하면 `application/octet-stream`입니다. `cookies`는 속성(`Path`, `Max-Age` 등)을 뺀 이름과 값만 담습니다.

## WebSocket

`webSocket(path)`은 핸드셰이크가 끝날 때까지 기다린 뒤 `TestWebSocket`을 반환합니다. 다음 예제는 받은 텍스트를 그대로 돌려주는 [에코 라우트](./websocket)를 검사합니다. `use`는 검사가 끝나면 연결을 닫습니다.

```kotlin
client.webSocket("/echo").use { socket ->
    socket.send("hi")
    assertEquals("hi", socket.receiveText())
}
```

| API | 동작 |
|---|---|
| `send(text)`, `send(bytes)` | 텍스트 또는 바이너리 메시지 전송 |
| `receiveText()`, `receiveBinary()` | 다음 메시지를 기다림. 조각난 메시지는 합쳐서 반환. 다른 종류의 메시지가 오면 실패 |
| `awaitClose()` | 다음 이벤트가 닫기 프레임이면 코드를 반환. 메시지가 먼저 오면 검사 실패 |
| `close()` | `1000`으로 닫고 서버의 닫기 프레임을 기다림 |

`webSocket(path, headers, timeout)`으로 핸드셰이크 헤더와 대기 시간(기본 5초)을 지정합니다. 이 시간 안에 메시지가 오지 않으면 `AssertionFailedError`로 실패합니다.

## Vaxel 교체

테스트에서 실제 결제 서비스의 호출을 피하려면 `VaxcerTestConfigurer`에서 `PaymentGateway`를 테스트용 구현으로 교체하세요. `configurer`로 이 설정을 쓸 테스트 클래스를 지정합니다.

```kotlin
class FakePayments : VaxcerTestConfigurer {
    override fun configure(builder: VaxcerBuilder) {
        builder.vaxels { replace(PaymentGateway::class, FakePaymentGateway()) }
    }
}

@VaxcerTest(App::class, configurer = FakePayments::class)
class CheckoutTest(private val client: TestClient)
```

## 직접 띄우기

테스트 코드에서 앱을 시작하려면 `startTestApplication`을 호출하세요. `use` 블록 안에서 응답을 검사하면 검증에 실패해도 앱이 종료됩니다.

```kotlin
startTestApplication<App> { properties("feature.beta" to true) }.use { app ->
    app.client.get("/health").expectStatus(200)
    val repo = app.vaxel<UserRepository>()
}
```

워커를 테스트하려면 `startTestApplication<App> { mode = ApplicationMode.WORKER }`로 시작하세요. `app.vaxel<T>()`로 서비스를 조회할 수 있습니다. `use` 블록을 벗어나면 워커가 중지됩니다. 워커 모드에서 `app.client`나 `app.port`에 접근하면 `IllegalStateException`이 발생합니다.
