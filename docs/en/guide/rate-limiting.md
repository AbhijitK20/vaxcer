---
description: Limit requests per client in a controller method or a web filter
---

# Rate limiting

Use `@RateLimit` to limit requests to one controller method. Register a `RateLimitFilter` to share a quota across routes.

## Limit one controller method

This search endpoint accepts up to 60 requests per client address in one minute. A 61st request in the same window receives 429.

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

When a request reaches this method, vaxcer counts it before it runs interceptors or binds arguments. Requests from the same address share the quota even if they use different path variable values or HTTP methods mapped to this handler. Other controller methods count requests separately.

The default key is `request.remoteAddress`. All requests with an unknown address share a key. To use the original client address behind a reverse proxy, see the [server's proxy settings](./server).

## Share a quota across routes

Create and register one `RateLimitFilter`. This filter allows 120 POST requests per minute per client address across all paths. Return `null` from the key function to skip a request. The filter runs before routing, so its policy also covers lambda routes and requests with no matching route.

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

In your own `WebFilter`, keep a `RateLimitFilter` in a field and return `limit.rejectIfLimited(request) ?: chain.proceed(request)`. This call counts each request it allows. Registering the same limiter separately can count a request twice.

## When a request receives HTTP 429 {#http-429}

Further requests for a key that has used its quota receive 429. The `Retry-After` header gives the seconds left until the next window, rounded up. With 1.2 seconds left, the header is `Retry-After: 2`.

A window starts when the policy counts its first request, and all keys share it. When the window ends, the counts of all keys reset together. If requests cluster around that moment, up to twice the quota can pass in a short time.

Each policy tracks up to 4,096 keys per window by default. When the count reaches `maxKeys`, even the first request for a new key receives 429 until the next window. Existing keys can use their remaining quota. Each application instance counts in its own memory. Adding instances raises the total quota accordingly, and a restart resets the counts.

The OpenAPI document includes the 429 response and `Retry-After` header for methods with `@RateLimit`. It does not include the 429 responses of a `RateLimitFilter`. If you need them, [add a response description](./openapi-customization#annotations) to the method.
