package org.vaxcer.web.client

import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ClientRequestCharsetTest {
    @Test
    fun `text uses the declared charset and preserves the content type`() {
        WebClient.create().use { client ->
            val type = "text/plain; profile=\"a;b\"; Charset=\"ISO-8859-1\""
            val request = client.post("/").textBody("é", type)
            assertEquals(type, request.headerValue("Content-Type"))
            assertContentEquals(byteArrayOf(0xE9.toByte()), request.body)
        }
    }

    @Test
    fun `text declares the default charset only for text media types other than SSE`() {
        val types = mapOf(
            "text/plain" to "text/plain; charset=UTF-8",
            "Text/Csv; header=present" to "Text/Csv; header=present; charset=UTF-8",
            "text/event-stream" to "text/event-stream",
            "application/json" to "application/json",
        )
        WebClient.create().use { client ->
            for ((type, expected) in types) {
                val request = client.post("/").textBody("é", type)
                assertEquals(expected, request.headerValue("Content-Type"))
                assertContentEquals("é".encodeToByteArray(), request.body)
            }
        }
    }

    @Test
    fun `text rejects an unsupported charset before sending the request`() {
        WebClient.create().use { client ->
            assertFailsWith<IllegalArgumentException> {
                client.post("/").textBody("text", "text/plain; charset=no-such-charset")
            }
        }
    }
}
