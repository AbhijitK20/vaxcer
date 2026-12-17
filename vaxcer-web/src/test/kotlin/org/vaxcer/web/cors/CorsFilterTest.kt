package org.vaxcer.web.cors

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

class CorsFilterTest {
    private val origin = "https://shop.example"
    private val filter = CorsFilter(CorsConfig(
        allowedOrigins = setOf(origin),
        allowedMethods = setOf(HttpMethod.POST),
        allowedHeaders = setOf("X-Order"),
        allowCredentials = true,
    ))

    private suspend fun preflight(from: String = origin, requestedMethod: String = "POST", requestedHeader: String = "x-order") =
        filter.filter(mockk<HttpRequest> {
            every { method } returns HttpMethod.OPTIONS
            every { headers } returns HttpHeaders.of(
                "Origin" to from,
                "Access-Control-Request-Method" to requestedMethod,
                "Access-Control-Request-Headers" to requestedHeader,
            )
        }) { fail("Preflight must finish before routing") }

    private suspend fun get(filter: CorsFilter, from: String?, response: HttpResponse = HttpResponse()): HttpResponse {
        val requestHeaders = HttpHeaders()
        if (from != null) requestHeaders["Origin"] = from
        val request = mockk<HttpRequest> {
            every { method } returns HttpMethod.GET
            every { headers } returns requestHeaders
        }
        return filter.filter(request) { response }
    }

    @Test
    fun `when the policy lists origins then all ordinary responses vary by origin`() = runTest {
        for (from in listOf(null, "https://other.example", origin)) {
            val response = HttpResponse(headers = HttpHeaders.of("Vary" to "Accept-Encoding"))
            val headers = get(filter, from, response).headers
            assertEquals(listOf("Accept-Encoding", "Origin"), headers.getAll("Vary"))
            assertEquals(from?.takeIf { it == origin }, headers["Access-Control-Allow-Origin"])
        }
    }

    @Test
    fun `when Vary already covers origin then the filter keeps all its values`() = runTest {
        for (value in listOf("Accept, oRiGiN", "*")) {
            val response = HttpResponse(headers = HttpHeaders.of("Vary" to "Accept-Encoding", "Vary" to value))
            val headers = get(filter, origin, response).headers
            assertEquals(listOf("Accept-Encoding", value), headers.getAll("Vary"))
        }
    }

    @Test
    fun `when the policy allows all origins then ordinary responses share the same headers`() = runTest {
        val wildcard = CorsFilter(CorsConfig(exposedHeaders = setOf("X-Total")))
        for (from in listOf(null, origin)) {
            val headers = get(wildcard, from).headers
            assertEquals("*", headers["Access-Control-Allow-Origin"])
            assertEquals("X-Total", headers["Access-Control-Expose-Headers"])
            assertNull(headers["Vary"])
        }
    }

    @Test
    fun `when a handler reuses its response then each request gets its own CORS headers`() = runTest {
        val shared = HttpResponse.ok("items")
        val allowed = get(filter, origin, shared)
        val denied = get(filter, "https://other.example", shared)

        assertEquals(origin, allowed.headers["Access-Control-Allow-Origin"])
        assertEquals("true", allowed.headers["Access-Control-Allow-Credentials"])
        assertNull(denied.headers["Access-Control-Allow-Origin"])
        assertNull(denied.headers["Access-Control-Allow-Credentials"])
        assertNull(shared.headers["Vary"])
        assertSame(shared.body, allowed.body)
        assertSame(shared.body, denied.body)
    }

    @Test
    fun `when a preflight matches the policy then it grants the requested origin and credentials`() = runTest {
        val response = preflight()

        assertEquals(204, response.status.code)
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
        assertEquals("true", response.headers["Access-Control-Allow-Credentials"])
        assertEquals("X-Order", response.headers["Access-Control-Allow-Headers"])
        assertEquals("POST", response.headers["Access-Control-Allow-Methods"])
        assertEquals("Origin, Access-Control-Request-Method, Access-Control-Request-Headers", response.headers["Vary"])
    }

    @Test
    fun `when any preflight constraint fails then the response denies access`() = runTest {
        for (response in listOf(
            preflight(from = "https://other.example"),
            preflight(requestedMethod = "DELETE"),
            preflight(requestedHeader = "X-Other"),
        )) {
            assertEquals(403, response.status.code)
            assertNull(response.headers["Access-Control-Allow-Origin"])
            assertEquals("Origin, Access-Control-Request-Method, Access-Control-Request-Headers", response.headers["Vary"])
        }
    }

    @Test
    fun `when credentials are enabled then the wildcard origin is rejected`() {
        assertFailsWith<IllegalArgumentException> { CorsConfig(allowedOrigins = setOf("*"), allowCredentials = true) }
    }
}
