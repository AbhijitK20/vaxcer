package org.vaxcer.test

import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import kotlinx.coroutines.flow.count
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ControllerResponseTest {
    @Test
    fun `GET and HEAD use the buffered byte count without changing the handler headers`() {
        val response = HttpResponse.ok("hello")
        response.headers["Content-Length"] = "123"
        val get = response.forMethod(HttpMethod.GET)
        val head = response.forMethod(HttpMethod.HEAD)

        assertEquals("5", get.headers["Content-Length"])
        assertContentEquals(response.body, get.body)
        assertEquals("5", head.headers["Content-Length"])
        assertTrue(head.body.isEmpty())
        assertEquals("123", response.headers["Content-Length"])
    }

    @Test
    fun `a 204 omits the length and HEAD omits the stream`() {
        val headers = HttpHeaders.of("Content-Length" to "0")
        val response = HttpResponse(HttpStatus.NO_CONTENT, headers, stream = flow { error("Unexpected collection") })
        assertNull(response.forMethod(HttpMethod.GET).headers["Content-Length"])
        val head = response.forMethod(HttpMethod.HEAD)
        assertNull(head.headers["Content-Length"])
        assertNull(head.stream)
    }

    @Test
    fun `a 304 keeps the declared length without a stream to check`() {
        val headers = HttpHeaders.of("Content-Length" to "5")
        val response = HttpResponse(HttpStatus.NOT_MODIFIED, headers, stream = flow { error("Unexpected collection") })
        val get = response.forMethod(HttpMethod.GET)
        assertEquals("5", get.headers["Content-Length"])
        assertNull(get.stream)
        assertTrue(get.body.isEmpty())
    }

    @Test
    fun `a stream checks the total byte count on each collection`() = runBlocking<Unit> {
        val stream = chunks(3)
        repeat(2) { assertEquals(2, stream.count()) }
        assertFailsWith<IOException> { chunks(4).count() }
        assertFailsWith<IOException> { chunks(2).count() }
    }

    @Test
    fun `stopping before the declared length cancels the producer without a length error`() = runBlocking {
        var finished = false
        val response = HttpResponse(headers = HttpHeaders.of("Content-Length" to "10"), stream = flow {
            try {
                emit(byteArrayOf(1))
                error("Unexpected demand")
            } finally {
                finished = true
            }
        })
        assertContentEquals(byteArrayOf(1), assertNotNull(response.forMethod(HttpMethod.GET).stream).first())
        assertTrue(finished)
    }

    private fun chunks(length: Int) = assertNotNull(
        HttpResponse(
            headers = HttpHeaders.of("Content-Length" to length.toString()),
            stream = flowOf(byteArrayOf(1), byteArrayOf(2, 3)),
        ).forMethod(HttpMethod.GET).stream,
    )
}
