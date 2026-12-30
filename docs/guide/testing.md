---
description: vaxcer-test로 HTTP 응답 검증, 폼·파일·쿠키·WebSocket 테스트, 테스트용 Vaxel 등록
---

# 테스트

<span id="controller"></span>

앱에 등록한 필터와 주입한 서비스까지 포함해 HTTP 응답을 검사하려면 `@VaxcerTest`와 `TestClient`를 사용하세요. 라우트 매칭, 인자 바인딩, 스트리밍 응답만 확인한다면 [서버 없이 컨트롤러를 테스트](./controller-testing)하세요.

## 테스트 의존성 {#test-dependencies}

테스트 클래스패스에 `vaxcer-test`를 추가하세요. Gradle에서 JUnit 테스트를 실행하려면 JUnit Platform을 켜고 테스트 런타임에 Jupiter 엔진과 플랫폼 런처를 추가하세요. JUnit API와 버전 제약은 `vaxcer-test`에서 가져옵니다.

```kotlin
dependencies {
    testImplementation("org.vaxcer:vaxcer-test:1.5.0")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }
```

## @VaxcerTest

`@VaxcerTest`를 붙이면 기본으로 `127.0.0.1`의 빈 포트에서 앱을 시작합니다. 테스트에서 사용할 `TestClient`와 Vaxel은 테스트 클래스의 생성자나 테스트 함수의 파라미터로 받으세요.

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

- `properties`에 지정한 값은 설정 파일과 환경 변수보다 우선합니다.
- 프로필은 선언한 순서로 적용합니다. `profiles = ["staging", "local"]`이면 두 프로필에 있는 같은 키는 `local`의 값을 사용합니다.
- `application`, `properties`, `profiles`, `configurer`가 같은 테스트 클래스는 앱 하나를 공유합니다. 한 클래스가 바꾼 Vaxel의 상태가 다른 클래스에 남을 수 있습니다. 프로필 순서가 다르면 별도 앱을 시작합니다. 테스트 실행이 모두 끝나면 앱을 종료합니다.
- 주입할 Vaxel은 파라미터 타입으로 찾습니다. 같은 타입의 후보가 여러 개면 컨테이너의 Vaxel 선택 규칙을 따릅니다. 이때 파라미터 이름도 비교합니다.
- 여러 테스트 클래스가 같은 설정을 쓰면 공통 부모 클래스에 어노테이션을 붙일 수 있습니다.

## TestClient

| 용도 | API |
|---|---|
| 요청 | `get`, `delete`, `head`, `post(path, body)`, `put`, `patch`, `request(method, path, body)` |
| 요청 설정 | `{ header(name, value); query(name, value); bearer(token); cookie(name, value); rawBody = "..."; body(bytes, contentType); form(...); multipart { ... }; timeout = ... }` |
| 검증 | `expectStatus(201)`, `expectHeader(name, value)`, `expectCookie(name, value)`, `expectJson("/a/0/b", value)`, `expectBody(value)` |
| JSON 타입 지정(`KType`) | `body(value, type)`, `expectJson("/a/0/b", value, type)`, `expectBody(value, type)` |
| 값 | `status`, `body`(문자열), `bytes`(바이트 배열), `json`(`JsonElement`), `body<T>()`, `header(name)`, `cookies`(`Set-Cookie`의 이름과 값) |

`TestClient`는 리다이렉트를 따라가지 않고 응답의 쿠키를 다음 요청에 보내지 않습니다. 요청 제한 시간은 기본 30초입니다. 바꾸려면 `timeout`에 `java.time.Duration`을 지정하세요.

`expectJson`은 JSON Pointer로 지정한 위치의 값을 검사합니다. 숫자는 타입이 달라도 값이 같으면 검사를 통과합니다. 검사에 실패하면 기대값과 실제값을 담은 `AssertionFailedError`가 발생합니다.

`body`로 전달한 값은 JSON으로 보냅니다. NDJSON처럼 다른 형식의 본문을 보내려면 `rawBody`에 문자열을 넣으세요.

```kotlin
client.post("/events") {
    header("Content-Type", "application/x-ndjson")
    rawBody = "{\"name\":\"a\"}\n{\"name\":\"b\"}"
}.expectStatus(200)
```

`@VaxcerTest`나 `startTestApplication`이 제공하는 클라이언트는 앱의 [JSON 코덱](./json)을 사용합니다. 클라이언트를 직접 만들 때는 `TestClient(baseUrl, codec)`이나 `ControllerTestClient(controller, codec = codec)`으로 코덱을 지정하세요. 두 클라이언트 모두 기본값은 `KotlinxJsonCodec()`입니다.

`Pet`이 `@Serializable`을 붙인 sealed 인터페이스라면 선언한 타입인 `List<Pet>`을 함께 전달하세요. 그래야 각 원소에 JSON 타입 식별자가 들어갑니다. 응답의 `pets` 필드에 있는 목록을 검사할 때는 `expectJson("/pets", pets, petListType)`을 쓰세요.

```kotlin
import kotlin.reflect.typeOf

val pets = listOf(Cat("Ada"))
val petListType = typeOf<List<Pet>>()
client.post("/pets") { body(pets, petListType) }
    .expectBody(pets, petListType)
```

## 폼, 파일, 쿠키

`form`은 `application/x-www-form-urlencoded` 본문을, `multipart`는 `multipart/form-data` 본문을 만듭니다. `cookie`는 `Cookie` 헤더에 값을 추가합니다. [폼과 파일 업로드 처리](./forms-and-uploads)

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

핸드셰이크 헤더와 대기 시간은 `webSocket(path, headers, timeout)`으로 지정하세요. 대기 시간은 기본 5초입니다. 이 시간 안에 메시지가 오지 않으면 `AssertionFailedError`가 발생합니다.

## Vaxel 교체

테스트에서 실제 결제 서비스를 호출하지 않으려면 `VaxcerTestConfigurer`에서 `PaymentGateway`를 테스트용 구현으로 교체하세요. 이 설정을 쓸 테스트 클래스의 `configurer`에 지정하면 됩니다.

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

## 테스트 코드에서 앱 시작하기 {#직접-띄우기}

테스트마다 앱을 따로 시작하고 종료하려면 `startTestApplication`을 호출하세요. `use` 블록 안에서 응답을 검사하면 검증에 실패해도 앱이 종료됩니다.

```kotlin
import org.vaxcer.test.startTestApplication

startTestApplication<App> { properties("feature.beta" to true) }.use { app ->
    app.client.get("/health").expectStatus(200)
    val repo = app.vaxel<UserRepository>()
}
```

[워커](./application-modes)를 테스트하려면 `startTestApplication<App> { mode = ApplicationMode.WORKER }`로 시작하고 `app.vaxel<T>()`로 서비스를 조회하세요. `use` 블록을 벗어나면 워커가 중지됩니다. 워커 모드에서 `app.client`나 `app.port`에 접근하면 `IllegalStateException`이 발생합니다.
