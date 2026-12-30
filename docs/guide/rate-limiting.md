---
description: 컨트롤러 메서드와 웹 필터에서 클라이언트별 요청 횟수 제한하기
---

# 요청 횟수 제한

컨트롤러 메서드 하나의 요청 횟수를 제한하려면 `@RateLimit`을 붙이세요. 여러 경로의 요청을 합쳐서 제한하려면 `RateLimitFilter`를 등록하세요.

## 컨트롤러 메서드 하나에 적용하기

다음 검색 API는 클라이언트 주소당 1분에 60회까지 요청을 받습니다. 같은 구간에 61번째 요청을 보내면 429를 받습니다.

```kotlin
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.RateLimit
import org.vaxcer.web.annotation.RequestParam

@Controller
class SearchController(private val search: SearchService) {
    @GetMapping("/search")
    @RateLimit(requests = 60, windowSeconds = 60)
    suspend fun list(@RequestParam q: String) = search.find(q)
}
```

요청이 이 메서드에 도달하면 인터셉터 실행과 인자 바인딩 전에 횟수를 셉니다. 같은 주소에서 이 메서드를 호출하면 경로 변수 값이나 HTTP 메서드가 달라도 한도를 공유합니다. 다른 컨트롤러 메서드는 별도로 셉니다.

기본 키는 `request.remoteAddress`입니다. 주소를 알 수 없는 요청은 모두 같은 키로 셉니다. 리버스 프록시 뒤에서 원래 클라이언트 주소를 쓰려면 [서버의 프록시 설정](./server)을 확인하세요.

## 여러 경로에 같은 한도 적용하기

`RateLimitFilter`를 한 번 생성해서 등록하세요. 아래 필터는 클라이언트 주소당 모든 POST 요청을 합쳐 1분에 120회까지 허용합니다. 키 함수가 `null`을 반환하면 그 요청은 세지 않습니다. 필터는 라우팅 전에 실행되므로 람다 라우트와 일치하는 경로가 없는 요청에도 적용됩니다.

```kotlin
import org.vaxcer.runVaxcer
import org.vaxcer.web.filter.RateLimitFilter
import org.vaxcer.web.http.HttpMethod
import kotlin.time.Duration.Companion.minutes

fun main() {
    runVaxcer<App> {
        filter(RateLimitFilter(requests = 120, window = 1.minutes) { request ->
            if (request.method == HttpMethod.POST) request.remoteAddress.orEmpty() else null
        })
    }
}
```

직접 작성한 `WebFilter`에서는 `RateLimitFilter`를 필드에 보관하고 `limit.rejectIfLimited(request) ?: chain.proceed(request)`를 반환하세요. 이 호출은 통과한 요청을 한 번 셉니다. 이 인스턴스를 별도 필터로도 등록하면 같은 요청을 두 번 셀 수 있습니다.

## HTTP 429를 받는 조건 {#http-429}

한도를 모두 쓴 키로 다시 요청하면 429를 받습니다. `Retry-After` 헤더는 다음 구간까지 남은 시간을 초 단위로 올림한 값입니다. 1.2초가 남았다면 `Retry-After: 2`입니다.

시간 구간은 정책이 첫 요청을 셀 때 시작하고, 모든 키가 같은 구간을 씁니다. 구간이 끝나면 모든 키의 횟수가 함께 초기화됩니다. 구간이 바뀌는 시점 앞뒤로 요청이 몰리면 짧은 시간에 한도의 두 배까지 통과할 수 있습니다.

정책 하나는 한 구간에 기본 4,096개의 키를 기록합니다. 키 수가 `maxKeys`에 도달하면 새 키의 첫 요청도 다음 구간까지 429를 받습니다. 이미 기록된 키는 남은 횟수를 쓸 수 있습니다. 횟수는 앱 인스턴스마다 메모리에 따로 셉니다. 인스턴스를 늘리면 전체 한도도 그만큼 커지고, 재시작하면 횟수가 초기화됩니다.

`@RateLimit`을 붙인 메서드의 OpenAPI 문서에는 429 응답과 `Retry-After` 헤더가 들어갑니다. `RateLimitFilter`의 429 응답은 들어가지 않으므로 필요하면 메서드에 [응답 설명](./openapi-customization#annotations)을 추가하세요.
