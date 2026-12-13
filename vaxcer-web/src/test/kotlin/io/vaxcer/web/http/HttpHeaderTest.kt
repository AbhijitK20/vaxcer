package io.vaxcer.web.http

import io.vaxcer.web.annotation.RequestHeader
import io.vaxcer.web.annotation.resolveName
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class HttpHeaderTest {
    @Test
    fun `when header access mixes enum and string names then both refer to the same case-insensitive field`() {
        val headers = HttpHeaders()
        headers[HttpHeader.SET_COOKIE] = "first=1"
        headers.add("set-cookie", "second=2")
        assertEquals("first=1", headers["Set-Cookie"])
        assertEquals(listOf("first=1", "second=2"), headers.getAll(HttpHeader.SET_COOKIE))
        headers.remove(HttpHeader.SET_COOKIE)
        assertFalse("Set-Cookie" in headers)
        assertFailsWith<IllegalArgumentException> { headers[HttpHeader.PARAMETER_NAME] }
    }

    @Test
    fun `when set replaces a repeated field then other lines keep their order and a copy keeps the old values`() {
        val headers = HttpHeaders.of("Vary" to "Origin", "X-Id" to "1", "vary" to "Accept", "X-ID" to "2")
        val copy = headers.copy()
        headers["VARY"] = "*"

        val originalLines = buildList { copy.forEach { name, value -> add("$name: $value") } }
        assertEquals(listOf("Vary: Origin", "X-Id: 1", "vary: Accept", "X-ID: 2"), originalLines)
        val lines = buildList { headers.forEach { name, value -> add("$name: $value") } }
        assertEquals(listOf("VARY: *", "X-Id: 1", "X-ID: 2"), lines)
        assertEquals(setOf("VARY", "X-Id"), headers.names)
        assertEquals(listOf("Origin", "Accept"), copy.getAll("vary"))
    }

    @Test
    fun `when a header parameter declares its name then resolution selects or infers one unambiguous name`() {
        assertEquals("Authorization", RequestHeader(header = HttpHeader.AUTHORIZATION).resolveName("token"))
        assertEquals("X-Tenant", RequestHeader("X-Tenant").resolveName("tenantId"))
        assertEquals("x-request-id", RequestHeader().resolveName("xRequestId"))
        assertFailsWith<IllegalArgumentException> { RequestHeader("X-Tenant", HttpHeader.HOST).resolveName("host") }
    }
}
