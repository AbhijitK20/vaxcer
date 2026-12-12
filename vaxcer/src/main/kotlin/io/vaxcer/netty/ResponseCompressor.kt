package io.vaxcer.netty

import io.netty.handler.codec.compression.StandardCompressionOptions
import io.netty.handler.codec.http.DefaultHttpResponse
import io.netty.handler.codec.http.HttpContentCompressor
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpVersion
import io.vaxcer.web.server.CompressionConfig

/**
 * Compresses responses whose media type [CompressionConfig.compresses] accepts. Leaves an already encoded response unchanged.
 * Skips a partial response, because its `Content-Range` counts bytes of the uncompressed body.
 * Weakens a strong `ETag`, because the compressed body is a different byte sequence (RFC 9110 8.8.1).
 */
internal class ResponseCompressor(private val config: CompressionConfig) :
    HttpContentCompressor(config.minResponseSize, StandardCompressionOptions.gzip(), StandardCompressionOptions.deflate()) {
    override fun beginEncode(response: HttpResponse, acceptEncoding: String): Result? {
        // The encoder changes compressed streams to chunked transfer, including streams with a known length.
        if (response is StreamingHttpResponse && response.requestVersion == HttpVersion.HTTP_1_0) return null
        val headers = response.headers()
        if (headers.contains(HttpHeaderNames.CONTENT_ENCODING) || headers.contains(HttpHeaderNames.CONTENT_RANGE)) return null
        if (!config.compresses(headers.get(HttpHeaderNames.CONTENT_TYPE))) return null
        val result = super.beginEncode(response, acceptEncoding) ?: return null
        headers.get(HttpHeaderNames.ETAG)?.takeIf { it.startsWith('"') }?.let { headers.set(HttpHeaderNames.ETAG, "W/$it") }
        return result
    }
}

/** Keeps the client's protocol version available when Netty selects the stream encoding. */
internal class StreamingHttpResponse(val requestVersion: HttpVersion, status: HttpResponseStatus) :
    DefaultHttpResponse(HttpVersion.HTTP_1_1, status)
