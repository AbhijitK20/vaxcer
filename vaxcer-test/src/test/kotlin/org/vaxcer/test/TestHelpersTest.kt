package org.vaxcer.test

import org.vaxcer.web.http.HttpMethod
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TestHelpersTest {
    @Test
    fun `when a path already contains a query then added values retain their order and encoding`() {
        val input = TestRequest().apply {
            query("tag", "a+b c")
            query("filter", "name=x&y")
            header("X-Example", "value")
        }
        val request = input.toRequest(HttpMethod.GET, "/items/a%2Fb?tag=one")
        assertEquals("/items/a%2Fb", request.path)
        assertEquals(listOf("one", "a+b c"), request.queryParameters["tag"])
        assertEquals("name=x&y", request.queryParameter("filter"))
        assertEquals("value", request.headers["x-example"])
        assertNull(request.headers["Content-Length"])
    }

    @Test
    fun `when request configuration replaces a JSON body then the chosen bytes and content type win`() {
        val request = testRequest(JsonMapper.builder().build(), mapOf("a" to "b")) {
            body("hello".encodeToByteArray(), "text/plain")
        }.toRequest(HttpMethod.POST, "/messages")
        assertEquals("hello", request.bodyAsText())
        assertEquals("text/plain", request.headers["Content-Type"])
        assertEquals("5", request.headers["Content-Length"])
        assertNull(request.bodyStream)
    }

    @Test
    fun `a streaming route receives the encoded bytes once and no buffered body`() = runBlocking<Unit> {
        val input = TestRequest().apply { rawBody = "£1" }
        val request = input.toRequest(HttpMethod.POST, "/files/a%2Fb?part=1") { method, path ->
            method == HttpMethod.POST && path == "/files/a%2Fb"
        }
        assertContentEquals(byteArrayOf(), request.body)
        assertEquals("3", request.headers["Content-Length"])
        val stream = assertNotNull(request.bodyStream)
        assertEquals(3L, stream.contentLength)
        assertContentEquals("£1".encodeToByteArray(), stream.single())
        assertFailsWith<IllegalStateException> { stream.count() }
    }

    @Test
    fun `explicit request framing takes precedence over the byte count`() {
        val input = TestRequest().apply {
            rawBody = "test"
            header("content-length", "8")
        }
        val fixed = input.toRequest(HttpMethod.POST, "/") { _, _ -> true }
        assertEquals(listOf("8"), fixed.headers.getAll("Content-Length"))
        assertEquals(8L, assertNotNull(fixed.bodyStream).contentLength)

        val chunked = TestRequest().apply {
            rawBody = "test"
            header("transfer-encoding", "chunked")
        }.toRequest(HttpMethod.POST, "/") { _, _ -> true }
        assertNull(chunked.headers["Content-Length"])
        assertNull(assertNotNull(chunked.bodyStream).contentLength)
    }

    @Test
    fun `a request without a body declares zero length only for methods that define content`() {
        for (method in listOf(HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH)) {
            assertEquals("0", TestRequest().toRequest(method, "/").headers["Content-Length"])
        }
        assertNull(TestRequest().toRequest(HttpMethod.DELETE, "/").headers["Content-Length"])
        val chunked = TestRequest().apply { header("Transfer-Encoding", "chunked") }.toRequest(HttpMethod.POST, "/")
        assertNull(chunked.headers["Content-Length"])
    }

    @Test
    fun `an explicit empty body has zero length and emits no chunks`() = runBlocking {
        val input = TestRequest().apply { body(byteArrayOf(), "application/octet-stream") }
        val request = input.toRequest(HttpMethod.POST, "/") { _, _ -> true }
        assertEquals("0", request.headers["Content-Length"])
        val stream = assertNotNull(request.bodyStream)
        assertEquals(0L, stream.contentLength)
        assertEquals(0, stream.count())
    }

    @Test
    fun `when form values and cookies are supplied then the request encodes them for HTTP`() {
        val request = TestRequest().apply {
            form("q" to "a b", "lang" to "한")
            cookie("a", "1")
            cookie("b", "2")
        }
        assertEquals("q=a+b&lang=%ED%95%9C", String(request.bodyBytes()!!, StandardCharsets.UTF_8))
        assertEquals("a=1; b=2", request.headers.single { it.first == "Cookie" }.second)
    }

    @Test
    fun `when a response sets cookies with attributes then lookup returns their names and values`() {
        val response = TestResponse(
            "GET /", 200, mapOf("set-cookie" to listOf("session=abc; Path=/; HttpOnly", "theme=dark")), ByteArray(0), JsonMapper(),
        )
        assertEquals(mapOf("session" to "abc", "theme" to "dark"), response.cookies)
        response.expectCookie("session", "abc")
        assertFailsWith<AssertionError> { response.expectCookie("theme", "light") }
    }

    @Test
    fun `when WebSocket messages arrive in fragments then the listener emits complete messages`() {
        val listener = TestWebSocket.Listener()
        val socket = FakeWebSocket()
        listener.onText(socket, "hel", false)
        listener.onText(socket, "lo", true)
        listener.onBinary(socket, ByteBuffer.wrap(byteArrayOf(1, 2)), false)
        listener.onBinary(socket, ByteBuffer.wrap(byteArrayOf(3)), true)
        listener.onClose(socket, 1001, "bye")

        assertEquals("hello", listener.messages.take())
        assertContentEquals(byteArrayOf(1, 2, 3), listener.messages.take() as ByteArray)
        assertEquals(1001, assertIs<TestWebSocket.Closed>(listener.messages.take()).code)
        assertEquals(4, socket.requested)
    }

    private class FakeWebSocket : WebSocket {
        var requested = 0L
        override fun request(n: Long) { requested += n }
        override fun sendText(data: CharSequence, last: Boolean) = throw UnsupportedOperationException()
        override fun sendBinary(data: ByteBuffer, last: Boolean) = throw UnsupportedOperationException()
        override fun sendPing(message: ByteBuffer) = throw UnsupportedOperationException()
        override fun sendPong(message: ByteBuffer) = throw UnsupportedOperationException()
        override fun sendClose(statusCode: Int, reason: String) = throw UnsupportedOperationException()
        override fun getSubprotocol() = ""
        override fun isOutputClosed() = false
        override fun isInputClosed() = false
        override fun abort() {}
    }
}
