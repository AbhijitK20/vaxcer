package org.vaxcer.security

import org.vaxcer.runtime.RequestContext
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.http.form
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CsrfFilterTest {
    private fun request(method: HttpMethod, path: String = "/", headers: Map<String, String> = emptyMap(), body: String = "") = object : HttpRequest {
        override val scheme = "https"
        override val method = method
        override val path = path
        override val headers = HttpHeaders().also { h -> headers.forEach { (name, value) -> h[name] = value } }
        override val queryParameters = emptyMap<String, List<String>>()
        override val pathVariables = emptyMap<String, String>()
        override val body = body.toByteArray()
    }

    /** Runs [handler] behind [filter] and returns the `Set-Cookie` header. */
    private fun exchange(filter: CsrfFilter, request: HttpRequest, handler: suspend () -> Unit = {}): String? = runBlocking(RequestContext("test")) {
        filter.filter(request) { handler(); HttpResponse.ok("done") }.headers["Set-Cookie"]
    }

    private fun assertForbidden(block: () -> Unit) {
        assertEquals(HttpStatus.FORBIDDEN, assertFailsWith<ResponseStatusException> { block() }.status)
    }

    private val cookieFilter = CsrfFilter(CsrfProperties(tokenStore = CsrfTokenStore.COOKIE))

    private fun cookieToken(): String {
        var token = ""
        val setCookie = exchange(cookieFilter, request(HttpMethod.GET)) { token = currentCsrfToken() }
        assertEquals("XSRF-TOKEN=$token; Path=/; Secure; SameSite=Lax", setCookie)
        return token
    }

    @Test
    fun `when a safe request has no token then it passes and gets no cookie`() {
        assertNull(exchange(cookieFilter, request(HttpMethod.GET)))
    }

    @Test
    fun `when the handler uses the token then the copy of the response is private and gets the cookie`() {
        val shared = HttpResponse.ok("done")
        val response = runBlocking(RequestContext("test")) { cookieFilter.filter(request(HttpMethod.GET)) { currentCsrfToken(); shared } }

        assertEquals("private", response.headers["Cache-Control"])
        assertTrue(response.headers["Set-Cookie"]!!.startsWith("XSRF-TOKEN="))
        assertTrue(shared.headers.getAll("Set-Cookie").isEmpty(), "The handler's response must stay unchanged")
    }

    @Test
    fun `when the header token matches the cookie token then a post passes`() {
        val token = cookieToken()
        val cookie = "XSRF-TOKEN=$token"

        var current = ""
        assertNull(exchange(cookieFilter, request(HttpMethod.POST, headers = mapOf("Cookie" to cookie, "X-CSRF-Token" to token))) { current = currentCsrfToken() })
        assertEquals(token, current)
        assertForbidden { exchange(cookieFilter, request(HttpMethod.POST, headers = mapOf("Cookie" to cookie))) }
        assertForbidden { exchange(cookieFilter, request(HttpMethod.DELETE, headers = mapOf("Cookie" to cookie, "X-CSRF-Token" to cookieToken()))) }
        assertForbidden { exchange(cookieFilter, request(HttpMethod.PUT, headers = mapOf("X-CSRF-Token" to token))) }
    }

    @Test
    fun `when the token store is the session then the session token is checked`() {
        val store = InMemorySessionStore()
        val sessions = SessionFilter(SessionProperties(), store)
        val csrf = CsrfFilter(CsrfProperties())
        fun send(method: HttpMethod, headers: Map<String, String> = emptyMap(), body: String = "", handler: suspend () -> Unit = {}): String? =
            runBlocking(RequestContext("test")) {
                sessions.filter(request(method, headers = headers, body = body)) { csrf.filter(it) { handler(); HttpResponse.ok("done") } }.headers["Set-Cookie"]
            }
        var token = ""
        val setCookie = send(HttpMethod.GET) { token = currentCsrfToken() }
        val cookie = "VAXCER_SESSION=" + setCookie!!.substringAfter("VAXCER_SESSION=").substringBefore(';')
        val form = mapOf("Content-Type" to "application/x-www-form-urlencoded")

        send(HttpMethod.POST, form + ("Cookie" to cookie), "name=kim&_csrf=$token")
        send(HttpMethod.PATCH, mapOf("Cookie" to cookie, "X-CSRF-Token" to token))
        assertForbidden { send(HttpMethod.POST, form + ("Cookie" to cookie), "_csrf=wrong") }
        assertForbidden { send(HttpMethod.POST, form, "_csrf=$token") }
    }

    @Test
    fun `when coroutines of one request ask for the token in parallel then they share one token`() {
        val sessions = SessionFilter(SessionProperties(), InMemorySessionStore())
        val csrf = CsrfFilter(CsrfProperties())
        // The race window is short, so repeat the request to make a lost token visible.
        repeat(200) {
            var tokens = emptyList<String>()
            var stored: String? = null
            runBlocking(RequestContext("test")) {
                sessions.filter(request(HttpMethod.GET)) {
                    csrf.filter(it) {
                        tokens = withContext(Dispatchers.Default) { List(16) { async { currentCsrfToken() } }.awaitAll() }
                        stored = currentSession()["org.vaxcer.security.csrf"]
                        HttpResponse.ok("done")
                    }
                }
            }
            assertEquals(setOf(stored), tokens.toSet(), "Forms rendered in parallel must share the token kept in the session")
        }
    }

    @Test
    fun `when the form carries the token then the handler reads the same parsed form`() {
        val token = cookieToken()
        val request = request(
            HttpMethod.POST,
            headers = mapOf("Cookie" to "XSRF-TOKEN=$token", "Content-Type" to "application/x-www-form-urlencoded"),
            body = "_csrf=$token&name=kim",
        )
        var name: String? = null
        exchange(cookieFilter, request) { name = request.form().field("name") }
        assertEquals("kim", name)
    }

    @Test
    fun `when browser headers show another origin then a post with a valid token is rejected`() {
        val token = cookieToken()
        fun post(vararg headers: Pair<String, String>) =
            exchange(cookieFilter, request(HttpMethod.POST, headers = mapOf("Cookie" to "XSRF-TOKEN=$token", "X-CSRF-Token" to token, "Host" to "app.example.com") + headers))

        post("Sec-Fetch-Site" to "same-origin", "Origin" to "https://app.example.com")
        post("Origin" to "https://app.example.com")
        post("Origin" to "https://app.example.com", "Host" to "APP.example.com:443")
        post()
        assertForbidden { post("Sec-Fetch-Site" to "cross-site") }
        assertForbidden { post("Sec-Fetch-Site" to "same-site", "Origin" to "https://app.example.com") }
        assertForbidden { post("Origin" to "https://evil.example") }
        assertForbidden { post("Origin" to "null") }
        assertForbidden { post("Origin" to "http://app.example.com") }
        assertForbidden { post("Origin" to "https://app.example.com:8443") }

        val trusting = CsrfFilter(CsrfProperties(tokenStore = CsrfTokenStore.COOKIE, trustedOrigins = setOf("https://admin.example.com")))
        exchange(trusting, request(HttpMethod.POST, headers = mapOf("Cookie" to "XSRF-TOKEN=$token", "X-CSRF-Token" to token, "Origin" to "https://admin.example.com", "Sec-Fetch-Site" to "same-site")))
    }

    @Test
    fun `when the path is ignored then a post without a token passes`() {
        val filter = CsrfFilter(CsrfProperties(tokenStore = CsrfTokenStore.COOKIE, ignoredPaths = listOf("/webhooks/**", "/hooks/*/events")))

        exchange(filter, request(HttpMethod.POST, "/webhooks"))
        exchange(filter, request(HttpMethod.POST, "/webhooks/github/push"))
        exchange(filter, request(HttpMethod.POST, "/hooks/github/events"))
        assertForbidden { exchange(filter, request(HttpMethod.POST, "/hooks/github/events/1")) }
        assertForbidden { exchange(filter, request(HttpMethod.POST, "/webhooksx")) }
    }

    @Test
    fun `when settings are invalid then the properties fail`() {
        assertFailsWith<IllegalArgumentException> { CsrfProperties(trustedOrigins = setOf("https://example.com/")) }
        assertFailsWith<IllegalArgumentException> { CsrfProperties(ignoredPaths = listOf("/a/**/b")) }
        assertFailsWith<IllegalArgumentException> { CsrfProperties(ignoredPaths = listOf("webhooks")) }
    }
}
