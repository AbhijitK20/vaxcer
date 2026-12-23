package org.vaxcer.web.http

import org.vaxcer.web.error.ResponseStatusException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HttpRequestTest {
    private fun request(bytes: ByteArray, contentType: String? = null) = object : HttpRequest {
        override val method = HttpMethod.POST
        override val path = "/"
        override val headers = HttpHeaders().apply { contentType?.let { this[HttpHeaders.CONTENT_TYPE] = it } }
        override val queryParameters = emptyMap<String, List<String>>()
        override val pathVariables = emptyMap<String, String>()
        override val body = bytes
    }

    @Test
    fun `buffered text uses the request charset and defaults to UTF-8`() {
        val latin1 = request(byteArrayOf(0xE9.toByte()), "text/plain; Charset=\"ISO-8859-1\"")
        assertEquals("é", latin1.bodyAsText())
        val utf8 = "é".encodeToByteArray()
        assertEquals("é", request(utf8, "text/plain").bodyAsText())
        assertEquals("é", request(utf8).bodyAsText())
    }

    @Test
    fun `an invalid or unsupported request charset returns 415`() {
        for (name in listOf("bad name", "no-such-charset")) {
            val request = request("text".encodeToByteArray(), "text/plain; charset=\"$name\"")
            val error = assertFailsWith<ResponseStatusException> { request.bodyAsText() }
            assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, error.status)
        }
    }
}
