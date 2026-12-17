package org.vaxcer.web.filter

import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse

/**
 * Wraps every request before routing, including requests that return 404 or 405.
 * Vaxels are applied automatically in `@Order` or `Ordered` order, with lower values on the outside.
 *
 * [FilterChain.proceed] returns a response for exceptions thrown by a handler or a downstream filter.
 * Exceptions thrown by this filter also become error responses.
 *
 * ```
 * @Component
 * class TimingFilter : WebFilter {
 *     override suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse {
 *         val start = System.nanoTime()
 *         return chain.proceed(request).also { log.info("{} {} {}ms", request.method, request.path, ...) }
 *     }
 * }
 * ```
 */
public fun interface WebFilter {
    public suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse
}

public fun interface FilterChain {
    public suspend fun proceed(request: HttpRequest): HttpResponse
}
