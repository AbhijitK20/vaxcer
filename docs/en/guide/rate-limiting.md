---
description: Limit requests per client in a controller method or a web filter
---

# Rate limiting

Use `@RateLimit` to limit requests to one controller method. Register a `RateLimitFilter` to share a quota across routes.

## Limit one controller method

This search endpoint accepts up to 60 requests per client address in one minute. A 61st request from the same address in the same window receives HTTP 429.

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

Once the router selects this method, the handler counts the request before running interceptors or binding arguments. Requests from the same address share the quota even if they use different path variable values or HTTP methods mapped to this handler. Other controller methods count requests separately.

The default key is `request.remoteAddress`. All requests with an unknown address share a key. To use the original client address behind a reverse proxy, configure the [server’s proxy settings](./server).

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

The first request counted by a policy starts a fixed window for all its keys. Counters reset together, including those for keys first seen near the end of the window. Further requests for a key that has used its quota receive HTTP 429. The `Retry-After` header gives the seconds left until the next window, rounded up. With 1.2 seconds left, the header is `Retry-After: 2`.

Each policy tracks up to 4,096 keys per window by default. When the count reaches `maxKeys`, even the first request for a new key receives 429 until the next window. Existing keys can use their remaining quota. Each application instance keeps its own counters in memory and resets them on restart.

The generated OpenAPI document includes the 429 response and `Retry-After` header on methods with `@RateLimit`. If a custom filter limits a specific route, you can [document that response](./openapi-customization) on the method.
