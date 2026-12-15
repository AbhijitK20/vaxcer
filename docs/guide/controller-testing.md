---
description: ControllerTestClient로 라우트 매칭, 인자 바인딩, 스트리밍 응답을 검사하는 방법
---

# 서버 없이 컨트롤러 테스트하기

[테스트 의존성](./testing#test-dependencies)을 추가하고 `ControllerTestClient`에 컨트롤러 인스턴스를 전달하세요. 생성자에 테스트 대역을 넣을 수 있습니다. 클라이언트는 메모리에서 요청 경로를 찾고 인자를 바인딩합니다. 앱 필터나 WebSocket 핸드셰이크를 검사하려면 [`@VaxcerTest`로 앱을 시작하세요](./testing).

## 응답 검사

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

## 컨트롤러 파라미터 검증

컨트롤러에 `@Positive`나 `@Min`과 같은 제약이 있으면 [Hibernate Validator](./validation) 같은 Jakarta Validation 구현체를 테스트 클래스패스에 추가하세요. `ControllerTestClient(controller, validator = factory.validator)`로 검증기를 전달하고 테스트가 끝나면 테스트에서 만든 `ValidatorFactory`를 닫으세요.
