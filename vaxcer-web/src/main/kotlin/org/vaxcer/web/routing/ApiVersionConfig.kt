package org.vaxcer.web.routing

import org.vaxcer.web.http.HttpRequest

/**
 * Reads the API version of a request. The [header] takes precedence over the [queryParameter].
 * A request with neither asks for [defaultVersion], or for no version if it is null.
 */
public data class ApiVersionConfig(
    val header: String? = null,
    val queryParameter: String? = null,
    val defaultVersion: String? = null,
) {
    init {
        require(header != null || queryParameter != null) { "Set a header or a query parameter that carries the API version" }
        require(header == null || header.isNotBlank()) { "The API version header name must not be blank" }
        require(queryParameter == null || queryParameter.isNotBlank()) { "The API version query parameter name must not be blank" }
    }

    /** Returns the requested version, or [defaultVersion] when the request does not name one. */
    public fun resolve(request: HttpRequest): String? =
        header?.let { request.headers[it] }?.trim()?.takeIf { it.isNotEmpty() }
            ?: queryParameter?.let { request.queryParameters[it]?.firstOrNull() }?.trim()?.takeIf { it.isNotEmpty() }
            ?: defaultVersion
}
