package org.vaxcer.web.http

import org.vaxcer.web.error.ResponseStatusException

/**
 * The request passed to a handler, independent of the underlying HTTP transport.
 *
 * [body] contains the full body for buffered routes. For streaming routes it is empty.
 * Read incoming chunks from [bodyStream] on streaming routes.
 */
public interface HttpRequest {
    public val method: HttpMethod

    /** Raw path without the query string, before decoding. */
    public val path: String

    public val headers: HttpHeaders

    public val queryParameters: Map<String, List<String>>

    /** Decoded path variables populated by the router. */
    public val pathVariables: Map<String, String>

    public val body: ByteArray

    /** Available only for routes that accept a streaming request body. */
    public val bodyStream: RequestBodyStream? get() = null

    /**
     * IP address of the client, or null if the transport does not know it.
     * Behind a trusted proxy, [org.vaxcer.web.filter.ForwardedHeadersFilter] replaces it with the forwarded client address.
     */
    public val remoteAddress: String? get() = null

    /** `https` for a TLS connection, otherwise `http`. A trusted proxy can override it through forwarded headers. */
    public val scheme: String get() = "http"

    /** The host and optional port that the client addressed, from the `Host` header. */
    public val host: String? get() = headers[HttpHeader.HOST]

    /** Cookies sent by the client. If a name repeats, the first value wins. */
    public val cookies: Map<String, String> get() = Cookies.parse(headers.getAll(HttpHeader.COOKIE))

    public fun pathVariable(name: String): String =
        pathVariables[name] ?: throw IllegalArgumentException("Missing path variable: $name")

    public fun queryParameter(name: String): String? = queryParameters[name]?.firstOrNull()

    /**
     * Decodes the buffered body with the charset in `Content-Type`, or UTF-8 if omitted.
     * Throws [ResponseStatusException] with status 415 for an invalid or unsupported charset.
     */
    public fun bodyAsText(): String {
        val charset = try {
            MediaTypes.charset(headers[HttpHeaders.CONTENT_TYPE])
        } catch (e: IllegalArgumentException) {
            throw ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported request charset", e)
        }
        return body.toString(charset)
    }
}
