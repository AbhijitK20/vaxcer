package io.vaxcer.netty

import io.netty.handler.codec.compression.StandardCompressionOptions
import io.netty.handler.codec.http.DefaultHttpResponse
import io.netty.handler.codec.http.HttpContent
import io.netty.handler.codec.http.HttpContentCompressor
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpHeaders
import io.netty.handler.codec.http.HttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpVersion
import io.vaxcer.web.server.CompressionConfig

/**
 * Compresses responses whose media type [CompressionConfig.compresses] accepts. Leaves an already encoded response unchanged.
 * Skips a partial response, because its `Content-Range` counts bytes of the uncompressed body.
 * Weakens a strong `ETag`, because the compressed body is a different byte sequence (RFC 9110 8.8.1).
 * Adds `Vary: Accept-Encoding` to every response it could compress, so a shared cache does not send a compressed body
 * to a client that did not accept it (RFC 9110 12.5.5).
 */
internal class ResponseCompressor(private val config: CompressionConfig) :
    HttpContentCompressor(config.minResponseSize, StandardCompressionOptions.gzip(), StandardCompressionOptions.deflate()) {
    override fun beginEncode(response: HttpResponse, acceptEncoding: String): Result? {
        // The encoder changes compressed streams to chunked transfer, including streams with a known length.
        if (response is StreamingHttpResponse && response.requestVersion == HttpVersion.HTTP_1_0) return null
        val headers = response.headers()
        if (headers.contains(HttpHeaderNames.CONTENT_ENCODING) || headers.contains(HttpHeaderNames.CONTENT_RANGE)) return null
        if (!config.compresses(headers.get(HttpHeaderNames.CONTENT_TYPE))) return null
        // The superclass sends a smaller full response uncompressed to every client.
        if (response !is HttpContent || response.content().readableBytes() >= config.minResponseSize) varyByAcceptEncoding(headers)
        val result = super.beginEncode(response, acceptEncoding) ?: return null
        headers.get(HttpHeaderNames.ETAG)?.takeIf { it.startsWith('"') }?.let { headers.set(HttpHeaderNames.ETAG, "W/$it") }
        return result
    }

    private fun varyByAcceptEncoding(headers: HttpHeaders) {
        val covered = headers.getAll(HttpHeaderNames.VARY).any { line ->
            line.split(',').any { token ->
                val field = token.trim()
                field == "*" || field.equals("Accept-Encoding", ignoreCase = true)
            }
        }
        if (!covered) headers.add(HttpHeaderNames.VARY, "Accept-Encoding")
    }
}

/** Keeps the client's protocol version available when Netty selects the stream encoding. */
internal class StreamingHttpResponse(val requestVersion: HttpVersion, status: HttpResponseStatus) :
    DefaultHttpResponse(HttpVersion.HTTP_1_1, status)
