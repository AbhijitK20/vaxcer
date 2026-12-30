---
description: WebFilter, HandlerInterceptor, 실행 순서, CORS
---

# 필터, 인터셉터, CORS

모든 요청에 공통 처리를 적용하려면 필터를 등록하세요. 어떤 컨트롤러 함수가 요청을 처리하는지 알아야 한다면 인터셉터를 사용하세요.

| 구분 | `WebFilter` | `HandlerInterceptor` |
|---|---|---|
| 적용 대상 | 필터 체인에 도달한 요청 (404, 람다 라우트 포함) | 컨트롤러 핸들러 |
| 시점 | 라우팅 전 | 라우팅 후, 인자 바인딩 전 |
| 핸들러 정보 | 없음 | `HandlerInfo` (컨트롤러, 함수, 경로, 어노테이션) |

필터와 인터셉터는 Vaxel로 등록하세요. 같은 종류가 여러 개면 `@Order`나 `Ordered`로 순서를 지정하세요. 기본값은 0이며 값이 작을수록 먼저 실행됩니다.

[서버의 동시 요청 한도](./server#concurrency)를 넘어 거절된 요청에는 필터도 실행되지 않습니다.

## WebFilter

다음 필터는 요청마다 처리 시간을 로그에 남깁니다.

```kotlin
import org.slf4j.LoggerFactory
import org.vaxcer.core.Component
import org.vaxcer.core.Order
import org.vaxcer.web.filter.FilterChain
import org.vaxcer.web.filter.WebFilter
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse

@Component
@Order(10)
class TimingFilter : WebFilter {
    private val log = LoggerFactory.getLogger(TimingFilter::class.java)

    override suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse {
        val start = System.nanoTime()
        val response = chain.proceed(request)
        log.info("{} {} {}us", request.method, request.path, (System.nanoTime() - start) / 1000)
        return response
    }
}
```

필터가 `chain.proceed`를 호출하지 않고 응답을 반환하면 이후 필터와 핸들러는 실행되지 않습니다. Vaxel로 만들지 않고 등록하려면 `runVaxcer<App> { filter(MyFilter()) }`를 사용하세요.

클라이언트별 호출 한도를 적용하려면 [요청 횟수 제한](./rate-limiting)을 참고하세요.

## HandlerInterceptor

다음 인터셉터는 `@RequiresRole`이 붙은 핸들러에만 적용되며, 역할이 없는 요청에 403으로 응답합니다. `AuthService`는 앱에서 구현하는 타입입니다.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.mvc.HandlerChain
import org.vaxcer.web.mvc.HandlerInfo
import org.vaxcer.web.mvc.HandlerInterceptor

annotation class RequiresRole(val value: String)

@Component
class RoleInterceptor(private val auth: AuthService) : HandlerInterceptor {
    // Evaluated once per handler at startup. Only matching handlers run this interceptor.
    override fun appliesTo(handler: HandlerInfo) = handler.findAnnotation<RequiresRole>() != null

    override suspend fun intercept(request: HttpRequest, handler: HandlerInfo, chain: HandlerChain): HttpResponse {
        val role = handler.findAnnotation<RequiresRole>()!!.value
        if (!auth.hasRole(request, role)) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return chain.proceed(request)
    }
}
```

`findAnnotation`은 핸들러 함수에서 어노테이션을 먼저 찾고, 없으면 컨트롤러 클래스에서 찾습니다.

## CORS

CORS 필터는 기본으로 꺼져 있습니다. 다른 출처인 `https://app.example.com`의 브라우저 요청을 허용하려면 필터를 켜고 출처와 HTTP 메서드를 지정하세요. `allowed-methods`의 기본값은 `GET`, `HEAD`, `POST`입니다. 브라우저 스크립트가 읽을 응답 헤더는 `exposed-headers`에 적으세요. [CORS 설정 키](/reference/configuration#server)

```toml
[vaxcer.server.cors]
enabled = true
allowed-origins = ["https://app.example.com"]
allowed-methods = ["GET", "POST", "PUT", "DELETE"]
allowed-headers = ["*"]
exposed-headers = ["X-Request-Id"]
allow-credentials = true
max-age = "30m"
```

코드로 출처를 지정하려면 `runVaxcer<App> { cors(CorsConfig(allowedOrigins = setOf("https://app.example.com"))) }`를 사용하세요.

- CORS 필터는 기본 순서의 필터보다 먼저 실행되고, 브라우저가 보내는 사전 요청(preflight)에 직접 응답합니다. 허용하지 않은 출처, 메서드, 헤더의 사전 요청에는 403으로 응답합니다.
- 사전 요청이 아니면 허용하지 않은 출처의 요청도 핸들러까지 전달됩니다. 응답에 `Access-Control-Allow-Origin`이 없어 브라우저가 스크립트의 읽기를 막습니다. CORS를 접근 제어로 쓰지 마세요.
- 출처를 목록으로 지정하면 응답의 `Vary`에 `Origin`을 추가합니다. 공유 캐시는 출처마다 응답을 따로 저장합니다.
- 모든 출처를 허용하려면 `allowed-origins = ["*"]`와 `allow-credentials = false`를 함께 설정하세요. `allow-credentials = true`와 와일드카드를 함께 지정하면 앱이 시작되지 않습니다.
