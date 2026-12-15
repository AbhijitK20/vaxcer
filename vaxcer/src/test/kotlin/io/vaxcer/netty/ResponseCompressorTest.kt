package io.vaxcer.netty

import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.LastHttpContent
import io.netty.util.ReferenceCountUtil
import io.vaxcer.web.server.CompressionConfig
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResponseCompressorTest {
    @Test
    fun `when an HTTP 1_0 stream has a known length then the compressor preserves its framing`() {
        val channel = EmbeddedChannel(ResponseCompressor(CompressionConfig()))
        try {
            val request = DefaultFullHttpRequest(HttpVersion.HTTP_1_0, HttpMethod.GET, "/")
            request.headers().set(HttpHeaderNames.ACCEPT_ENCODING, "gzip")
            channel.writeInbound(request)
            ReferenceCountUtil.release(channel.readInbound<Any>())
            val response = StreamingHttpResponse(HttpVersion.HTTP_1_0, HttpResponseStatus.OK)
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/plain").set(HttpHeaderNames.CONTENT_LENGTH, "0")
            channel.writeOutbound(response, LastHttpContent.EMPTY_LAST_CONTENT)

            val headers = channel.readOutbound<HttpResponse>().headers()
            assertEquals("0", headers.get(HttpHeaderNames.CONTENT_LENGTH))
            assertNull(headers.get(HttpHeaderNames.CONTENT_ENCODING))
            assertNull(headers.get(HttpHeaderNames.TRANSFER_ENCODING))
        } finally {
            channel.finishAndReleaseAll()
        }
    }

    private fun encodingOf(contentType: String, size: Int, contentEncoding: String? = null, acceptEncoding: String = "gzip, deflate"): String? =
        headersOf(contentType, size, contentEncoding, acceptEncoding).get(HttpHeaderNames.CONTENT_ENCODING)

    private fun headersOf(
        contentType: String,
        size: Int,
        contentEncoding: String? = null,
        acceptEncoding: String = "gzip, deflate",
        extra: Map<String, String> = emptyMap(),
    ): io.netty.handler.codec.http.HttpHeaders {
        val channel = EmbeddedChannel(ResponseCompressor(CompressionConfig(minResponseSize = 100)))
        channel.writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/").apply {
            headers().set(HttpHeaderNames.ACCEPT_ENCODING, acceptEncoding)
        })
        channel.readInbound<Any>().let(io.netty.util.ReferenceCountUtil::release)
        val response = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK, Unpooled.wrappedBuffer(ByteArray(size) { 'a'.code.toByte() }))
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType).set(HttpHeaderNames.CONTENT_LENGTH, size)
        contentEncoding?.let { response.headers().set(HttpHeaderNames.CONTENT_ENCODING, it) }
        extra.forEach { (name, value) -> response.headers().set(name, value) }
        channel.writeOutbound(response)
        val head = channel.readOutbound<HttpResponse>()
        val headers = head.headers().copy()
        channel.finishAndReleaseAll()
        io.netty.util.ReferenceCountUtil.release(head)
        return headers
    }

    @Test
    fun `when a listed media type exceeds the size threshold then compression is enabled`() {
        assertEquals("gzip", encodingOf("application/json", 500))
        assertEquals("deflate", encodingOf("text/html; charset=UTF-8", 500, acceptEncoding = "deflate"))
    }

    @Test
    fun `when a response is ineligible for compression then its encoding stays unchanged`() {
        assertNull(encodingOf("image/png", 500))
        assertNull(encodingOf("text/event-stream", 500))
        assertNull(encodingOf("application/json", 50))
        assertEquals("br", encodingOf("application/json", 500, contentEncoding = "br"))
        assertNull(encodingOf("application/json", 500, acceptEncoding = "identity"))
    }

    @Test
    fun `when a response contains a byte range then compression is skipped`() {
        assertNull(headersOf("text/plain", 500, extra = mapOf("Content-Range" to "bytes 0-499/2000")).get(HttpHeaderNames.CONTENT_ENCODING))
    }

    @Test
    fun `when compression changes the representation then a strong ETag becomes weak`() {
        val compressed = headersOf("text/plain", 500, extra = mapOf("ETag" to "\"abc\""))
        assertEquals("gzip", compressed.get(HttpHeaderNames.CONTENT_ENCODING))
        assertEquals("W/\"abc\"", compressed.get(HttpHeaderNames.ETAG))
        assertEquals("\"abc\"", headersOf("image/png", 500, extra = mapOf("ETag" to "\"abc\"")).get(HttpHeaderNames.ETAG))
    }

    @Test
    fun `when a response could be compressed then Vary lists Accept-Encoding for every client`() {
        assertEquals(listOf("Accept-Encoding"), headersOf("text/plain", 500).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("Accept-Encoding"), headersOf("text/plain", 500, acceptEncoding = "identity").getAll(HttpHeaderNames.VARY))
    }

    @Test
    fun `when a response is never compressed then Vary is not added`() {
        assertNull(headersOf("image/png", 500).get(HttpHeaderNames.VARY))
        assertNull(headersOf("text/plain", 50).get(HttpHeaderNames.VARY))
        assertNull(headersOf("text/plain", 500, contentEncoding = "br").get(HttpHeaderNames.VARY))
    }

    @Test
    fun `when Vary already exists then Accept-Encoding is added once`() {
        assertEquals(listOf("Origin", "Accept-Encoding"), headersOf("text/plain", 500, extra = mapOf("Vary" to "Origin")).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("origin, accept-encoding"), headersOf("text/plain", 500, extra = mapOf("Vary" to "origin, accept-encoding")).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("*"), headersOf("text/plain", 500, extra = mapOf("Vary" to "*")).getAll(HttpHeaderNames.VARY))
    }
}
