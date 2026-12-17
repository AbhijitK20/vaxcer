package org.vaxcer.netty

import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.compression.StandardCompressionOptions
import io.netty.handler.codec.http.DefaultHttpResponse
import io.netty.handler.codec.http.HttpContentCompressor
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpHeaders
import io.netty.handler.codec.http.HttpObject
import io.netty.handler.codec.http.HttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpStatusClass
import io.netty.handler.codec.http.HttpVersion
import org.vaxcer.web.server.CompressionConfig

/**
 * Compresses responses whose media type [CompressionConfig.compresses] accepts. Leaves an already encoded response unchanged.
 * Skips a partial response, because its `Content-Range` counts bytes of the uncompressed body.
 * Weakens a strong `ETag`, because the compressed body is a different byte sequence (RFC 9110 8.8.1).
 * Adds `Vary: Accept-Encoding` to every response with such a media type, so a shared cache does not send a compressed body
 * to a client that did not accept it (RFC 9110 12.5.5).
 */
internal class ResponseCompressor(private val config: CompressionConfig) :
    HttpContentCompressor(config.minResponseSize, StandardCompressionOptions.gzip(), StandardCompressionOptions.deflate()) {
    override fun encode(ctx: ChannelHandlerContext, msg: HttpObject, out: MutableList<Any>) {
        // Netty does not call beginEncode for HEAD, 304, or HTTP/1.0 responses, but caches still need their Vary.
        if (msg is HttpResponse && variesByEncoding(msg)) varyByAcceptEncoding(msg.headers())
        super.encode(ctx, msg, out)
    }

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

    /** Body size is not part of the decision, because a 304 response has no body to measure. */
    private fun variesByEncoding(response: HttpResponse): Boolean {
        val status = response.status()
        if (status.codeClass() == HttpStatusClass.INFORMATIONAL) return false
        val headers = response.headers()
        if (headers.contains(HttpHeaderNames.CONTENT_ENCODING)) return false
        val contentType = headers.get(HttpHeaderNames.CONTENT_TYPE)
        if (config.compresses(contentType)) return true
        // A 304 or 206 can omit the full representation's media type, and a multipart 206 hides it.
        val typeUnknown = contentType == null || contentType.substringBefore(';').trim().equals("multipart/byteranges", ignoreCase = true)
        return typeUnknown && (status == HttpResponseStatus.NOT_MODIFIED || status == HttpResponseStatus.PARTIAL_CONTENT)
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
