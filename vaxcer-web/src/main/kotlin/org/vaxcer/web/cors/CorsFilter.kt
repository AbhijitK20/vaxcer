package org.vaxcer.web.cors

import org.vaxcer.core.Ordered
import org.vaxcer.web.filter.FilterChain
import org.vaxcer.web.filter.WebFilter
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.http.varyBy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

public class CorsConfig(
    /** An exact origin such as `https://app.example.com` or the wildcard `*`. */
    public val allowedOrigins: Set<String> = setOf("*"),
    public val allowedMethods: Set<HttpMethod> = setOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST),
    /** The wildcard `*` allows all headers listed in a preflight request. */
    public val allowedHeaders: Set<String> = setOf("*"),
    public val exposedHeaders: Set<String> = emptySet(),
    public val allowCredentials: Boolean = false,
    public val maxAge: Duration? = 30.minutes,
) {
    init {
        require(!(allowCredentials && "*" in allowedOrigins)) {
            "List explicit origins in allowedOrigins when allowCredentials is true. The wildcard '*' is not allowed"
        }
        require(allowedOrigins.isNotEmpty()) { "allowedOrigins must contain at least one origin" }
    }

    internal val anyOrigin = "*" in allowedOrigins
    internal val anyHeader = "*" in allowedHeaders
    internal val allowedHeadersLower = allowedHeaders.mapTo(HashSet()) { it.lowercase() }
}

/**
 * Handles CORS before other filters and answers preflight (OPTIONS) requests before routing.
 * Register a `@Vaxel` or configure `runVaxcer { cors(CorsConfig(...)) }` to enable it.
 */
public class CorsFilter(private val config: CorsConfig) : WebFilter, Ordered {
    override val order: Int = Ordered.HIGHEST + 100

    override suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse {
        val origin = request.headers[ORIGIN]
        val allowedOrigin = if (config.anyOrigin) "*" else origin?.takeIf { it in config.allowedOrigins }

        if (origin != null && request.method == HttpMethod.OPTIONS && REQUEST_METHOD in request.headers) {
            return preflight(request, allowedOrigin).also {
                it.headers[VARY] = "$ORIGIN, $REQUEST_METHOD, $REQUEST_HEADERS"
            }
        }

        val response = chain.proceed(request)
        // A handler can reuse its response across requests with different origins.
        val headers = response.headers.copy()
        if (!config.anyOrigin) headers.varyBy(ORIGIN)
        if (allowedOrigin != null) {
            headers[ALLOW_ORIGIN] = allowedOrigin
            if (config.allowCredentials) headers[ALLOW_CREDENTIALS] = "true"
            if (config.exposedHeaders.isNotEmpty()) headers[EXPOSE_HEADERS] = config.exposedHeaders.joinToString(", ")
        }
        return HttpResponse(response.status, headers, response.body, response.stream, response.webSocket)
    }

    private fun preflight(request: HttpRequest, allowedOrigin: String?): HttpResponse {
        val method = HttpMethod.resolve(request.headers[REQUEST_METHOD].orEmpty())
        val requestedHeaders = request.headers[REQUEST_HEADERS].orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val headersAllowed = config.anyHeader || requestedHeaders.all { it.lowercase() in config.allowedHeadersLower }

        if (allowedOrigin == null || method == null || method !in config.allowedMethods || !headersAllowed) {
            return HttpResponse.status(HttpStatus.FORBIDDEN)
        }

        val response = HttpResponse.noContent()
        val headers = response.headers
        headers[ALLOW_ORIGIN] = allowedOrigin
        headers[ALLOW_METHODS] = config.allowedMethods.sorted().joinToString(", ")
        if (requestedHeaders.isNotEmpty()) {
            headers[ALLOW_HEADERS] = if (config.anyHeader) requestedHeaders.joinToString(", ") else config.allowedHeaders.joinToString(", ")
        }
        if (config.allowCredentials) headers[ALLOW_CREDENTIALS] = "true"
        config.maxAge?.let { headers[MAX_AGE] = it.inWholeSeconds.toString() }
        return response
    }

    private companion object {
        const val ORIGIN = "Origin"
        const val VARY = "Vary"
        const val REQUEST_METHOD = "Access-Control-Request-Method"
        const val REQUEST_HEADERS = "Access-Control-Request-Headers"
        const val ALLOW_ORIGIN = "Access-Control-Allow-Origin"
        const val ALLOW_METHODS = "Access-Control-Allow-Methods"
        const val ALLOW_HEADERS = "Access-Control-Allow-Headers"
        const val ALLOW_CREDENTIALS = "Access-Control-Allow-Credentials"
        const val EXPOSE_HEADERS = "Access-Control-Expose-Headers"
        const val MAX_AGE = "Access-Control-Max-Age"
    }
}
