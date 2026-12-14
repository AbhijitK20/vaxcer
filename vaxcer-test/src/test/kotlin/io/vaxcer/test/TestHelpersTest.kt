package io.vaxcer.test

import io.vaxcer.web.http.HttpMethod
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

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
    }

    @Test
    fun `when request configuration replaces a JSON body then the chosen bytes and content type win`() {
        val request = testRequest(JsonMapper.builder().build(), mapOf("a" to "b")) {
            body("hello".encodeToByteArray(), "text/plain")
        }.toRequest(HttpMethod.POST, "/messages")
        assertEquals("hello", request.bodyAsText())
        assertEquals("text/plain", request.headers["Content-Type"])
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
