package org.vaxcer.netty

import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.DefaultHttpContent
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.LastHttpContent
import io.netty.util.ReferenceCountUtil
import org.vaxcer.web.server.CompressionConfig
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
        contentType: String?,
        size: Int,
        contentEncoding: String? = null,
        acceptEncoding: String = "gzip, deflate",
        extra: Map<String, String> = emptyMap(),
        status: HttpResponseStatus = HttpResponseStatus.OK,
        method: HttpMethod = HttpMethod.GET,
        config: CompressionConfig = CompressionConfig(minResponseSize = 100),
    ): io.netty.handler.codec.http.HttpHeaders {
        val channel = EmbeddedChannel(ResponseCompressor(config))
        channel.writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, method, "/").apply {
            headers().set(HttpHeaderNames.ACCEPT_ENCODING, acceptEncoding)
        })
        channel.readInbound<Any>().let(io.netty.util.ReferenceCountUtil::release)
        val response = DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(ByteArray(size) { 'a'.code.toByte() }))
        contentType?.let { response.headers().set(HttpHeaderNames.CONTENT_TYPE, it) }
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, size)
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

    private fun streamingVaryOf(acceptEncoding: String): List<String> {
        val channel = EmbeddedChannel(ResponseCompressor(CompressionConfig(minResponseSize = 100)))
        try {
            channel.writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/").apply {
                headers().set(HttpHeaderNames.ACCEPT_ENCODING, acceptEncoding)
            })
            ReferenceCountUtil.release(channel.readInbound<Any>())
            val response = StreamingHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK)
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/plain")
            channel.writeOutbound(response, DefaultHttpContent(Unpooled.wrappedBuffer(ByteArray(500))), LastHttpContent.EMPTY_LAST_CONTENT)
            return channel.readOutbound<HttpResponse>().headers().getAll(HttpHeaderNames.VARY)
        } finally {
            channel.finishAndReleaseAll()
        }
    }

    @Test
    fun `when a response has a listed media type then Vary lists Accept-Encoding for every client`() {
        assertEquals(listOf("Accept-Encoding"), headersOf("text/plain", 500).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("Accept-Encoding"), headersOf("text/plain", 500, acceptEncoding = "identity").getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("Accept-Encoding"), headersOf("text/plain", 50).getAll(HttpHeaderNames.VARY))
    }

    @Test
    fun `when a streaming response has a listed media type then Vary lists Accept-Encoding once`() {
        assertEquals(listOf("Accept-Encoding"), streamingVaryOf("gzip"))
        assertEquals(listOf("Accept-Encoding"), streamingVaryOf("identity"))
    }

    @Test
    fun `when a partial, 304, or HEAD response is sent uncompressed then Vary still lists Accept-Encoding`() {
        val partial = headersOf("text/plain", 500, extra = mapOf("Content-Range" to "bytes 0-499/2000"), status = HttpResponseStatus.PARTIAL_CONTENT)
        assertEquals(listOf("Accept-Encoding"), partial.getAll(HttpHeaderNames.VARY))
        val notModified = headersOf("text/plain", 0, extra = mapOf("Vary" to "Origin"), status = HttpResponseStatus.NOT_MODIFIED)
        assertEquals(listOf("Origin", "Accept-Encoding"), notModified.getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("Accept-Encoding"), headersOf(null, 0, status = HttpResponseStatus.NOT_MODIFIED).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("Accept-Encoding"), headersOf("text/plain", 500, method = HttpMethod.HEAD).getAll(HttpHeaderNames.VARY))
    }

    @Test
    fun `when a 206 response hides the media type of the full representation then Vary still lists Accept-Encoding`() {
        val range = mapOf("Vary" to "Origin", "Content-Range" to "bytes 0-99/2000")
        val untyped = headersOf(null, 100, extra = range, status = HttpResponseStatus.PARTIAL_CONTENT)
        assertEquals(listOf("Origin", "Accept-Encoding"), untyped.getAll(HttpHeaderNames.VARY))
        val multipart = headersOf("multipart/byteranges; boundary=THIS_STRING_SEPARATES", 300, extra = mapOf("Vary" to "Origin"), status = HttpResponseStatus.PARTIAL_CONTENT)
        assertEquals(listOf("Origin", "Accept-Encoding"), multipart.getAll(HttpHeaderNames.VARY))
    }

    @Test
    fun `when multipart byteranges is a listed media type then a 200 response still lists Accept-Encoding`() {
        val config = CompressionConfig(minResponseSize = 100, mimeTypes = setOf("multipart/*"))
        val type = "multipart/byteranges; boundary=THIS_STRING_SEPARATES"
        val gzip = headersOf(type, 500, extra = mapOf("Vary" to "Origin"), config = config)
        assertEquals("gzip", gzip.get(HttpHeaderNames.CONTENT_ENCODING))
        assertEquals(listOf("Origin", "Accept-Encoding"), gzip.getAll(HttpHeaderNames.VARY))
        val identity = headersOf(type, 500, acceptEncoding = "identity", extra = mapOf("Vary" to "Origin"), config = config)
        assertEquals(listOf("Origin", "Accept-Encoding"), identity.getAll(HttpHeaderNames.VARY))
    }

    @Test
    fun `when a response cannot be compressed then Vary is not added`() {
        assertNull(headersOf("image/png", 500).get(HttpHeaderNames.VARY))
        assertNull(headersOf("text/plain", 500, contentEncoding = "br").get(HttpHeaderNames.VARY))
        assertNull(headersOf("image/png", 0, status = HttpResponseStatus.NOT_MODIFIED).get(HttpHeaderNames.VARY))
        assertNull(headersOf("image/png", 100, extra = mapOf("Content-Range" to "bytes 0-99/2000"), status = HttpResponseStatus.PARTIAL_CONTENT).get(HttpHeaderNames.VARY))
        assertNull(headersOf(null, 0).get(HttpHeaderNames.VARY))
        assertNull(headersOf(null, 0, status = HttpResponseStatus.NO_CONTENT).get(HttpHeaderNames.VARY))
    }

    @Test
    fun `when Vary already exists then Accept-Encoding is added once`() {
        assertEquals(listOf("Origin", "Accept-Encoding"), headersOf("text/plain", 500, extra = mapOf("Vary" to "Origin")).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("origin, accept-encoding"), headersOf("text/plain", 500, extra = mapOf("Vary" to "origin, accept-encoding")).getAll(HttpHeaderNames.VARY))
        assertEquals(listOf("*"), headersOf("text/plain", 500, extra = mapOf("Vary" to "*")).getAll(HttpHeaderNames.VARY))
    }
}
