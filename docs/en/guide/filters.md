---
description: Web filters, handler interceptors, execution order, and CORS
---

# Filters, interceptors, and CORS

Use a filter for work that applies to every request. Use an interceptor when the work depends on which controller method will handle the request.

| Property | `WebFilter` | `HandlerInterceptor` |
|---|---|---|
| Applies to | Requests that reach the filter chain, including 404s and lambda routes | Controller handlers |
| Runs | Before routing | After routing, before argument binding |
| Handler metadata | None | `HandlerInfo` (controller, function, path, annotations) |

Register filters and interceptors as Vaxels. When there are several of the same kind, use `@Order` or `Ordered` to set their order. The default is 0. Lower values run first.

Filters do not run for requests rejected at the [server's concurrent request limit](./server#concurrency).

## WebFilter

This filter logs the time spent on each request.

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

If a filter returns a response without calling `chain.proceed`, the remaining filters and handler do not run. To register a filter that is not a Vaxel, use `runVaxcer<App> { filter(MyFilter()) }`.

To limit the number of requests per client, see [Rate limiting](./rate-limiting).

## HandlerInterceptor

This interceptor applies only to handlers with `@RequiresRole` and returns 403 for a request without the role. `AuthService` is a type that your application implements.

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

`findAnnotation` checks the handler function first and then its controller class.

## CORS

The CORS filter is off by default. To allow browser requests from another origin, `https://app.example.com`, turn it on and specify the origin and HTTP methods. `allowed-methods` defaults to `GET`, `HEAD`, and `POST`. List the response headers that browser scripts can read in `exposed-headers`. [CORS configuration keys](/en/reference/configuration#server)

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

To configure an origin in code, use `runVaxcer<App> { cors(CorsConfig(allowedOrigins = setOf("https://app.example.com"))) }`.

- The CORS filter runs before filters with the default order and responds to the browser's preflight requests itself. It returns 403 for a preflight request with an origin, method, or header that is not allowed.
- Other requests from an origin that is not allowed still reach the handler. The response has no `Access-Control-Allow-Origin`, so the browser prevents scripts from reading it. Do not use CORS as access control.
- With an origin list, the filter adds `Origin` to the `Vary` header of responses. A shared cache keeps one response for each origin.
- To allow all origins, set `allowed-origins = ["*"]` and `allow-credentials = false`. The application does not start if you combine the wildcard with `allow-credentials = true`.
