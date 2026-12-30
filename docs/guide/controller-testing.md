---
description: ControllerTestClient로 라우트 매칭, 인자 바인딩, 스트리밍 응답을 검사하는 방법
---

# 서버 없이 컨트롤러 테스트하기

포트를 열지 않고 컨트롤러의 라우트 매칭, 인자 바인딩, 응답을 검사하려면 [테스트 의존성](./testing#test-dependencies)을 추가하고 `ControllerTestClient`에 컨트롤러 인스턴스를 전달하세요. 컨트롤러 생성자에는 테스트 대역을 넣을 수 있습니다.

`ControllerTestClient`는 필터, 인터셉터, 접근 정책, `@ControllerAdvice`를 적용하지 않습니다. 이 기능이나 WebSocket 핸드셰이크를 검사하려면 [`@VaxcerTest`로 앱을 시작하세요](./testing).

## 응답 검사

일반 응답은 `get`, `post`, `request`로 검사하세요. 스트리밍 응답은 `exchange`로 받으면 본문을 읽기 전에 상태와 헤더를 확인할 수 있습니다. 다음 예제는 JSON 응답을 검사한 뒤 끝나지 않는 스트림에서 이벤트 하나를 읽습니다.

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

`first()`는 이벤트 하나를 받으면 수집을 중단합니다. `sseEvents`는 여러 청크에 걸친 이벤트를 하나로 합칩니다. `limit`은 이벤트 하나의 최대 바이트 수입니다.

바이트 스트림에서 청크를 최대 `n`개 읽으려면 `stream.take(n).toList()`를 사용하세요. 청크 하나에 이벤트의 일부만 들어 있을 수도 있습니다.

요청 제한 시간은 핸들러 호출에만 적용되고 스트림 수집에는 적용되지 않습니다. 스트림이 멈출 수 있다면 수집 코드를 `withTimeout`으로 감싸세요.

## 컨트롤러 파라미터 검증

파라미터 검증까지 테스트하려면 테스트 클래스패스에 [Hibernate Validator](./validation)를 추가하고, 검증기를 만들어 클라이언트에 전달하세요. 다음 테스트는 [`OrderController`](./validation#경로-변수와-쿼리-파라미터-검증)에 계정 ID `0`을 보내 HTTP 400과 오류 필드 `id`를 확인합니다. 클라이언트는 검증기를 닫지 않으므로 `use`로 직접 닫으세요.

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

## API 버전 핸들러 호출 {#api-version}

[`@ApiVersion`](./controllers#api-versioning) 핸들러를 호출하려면 앱의 `vaxcer.server.api-version`과 같은 값으로 `ApiVersionConfig`를 만들어 전달하세요. 요청에 버전 헤더를 지정하면 해당 버전의 핸들러를 호출합니다. 다음 코드는 `runBlocking` 같은 코루틴 안에서 실행하세요.

```kotlin
import org.vaxcer.web.routing.ApiVersionConfig

val client = ControllerTestClient(OrderController(), apiVersion = ApiVersionConfig(header = "API-Version"))
client.get("/orders/1") { header("API-Version", "1") }.expectStatus(200)
```
