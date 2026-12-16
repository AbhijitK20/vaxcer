package io.vaxcer.security

import io.vaxcer.runtime.RequestContext
import io.vaxcer.runtime.currentRequestContext
import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

class SessionFilterTest {
    private class RecordingStore : SessionStore {
        val data = HashMap<String, String>()
        val ttls = HashMap<String, Duration>()
        var loads = 0

        override suspend fun load(id: String): String? = data[id].also { loads++ }
        override suspend fun save(id: String, data: String, ttl: Duration) {
            this.data[id] = data
            ttls[id] = ttl
        }
        override suspend fun delete(id: String) {
            data.remove(id)
        }
    }

    private val store = RecordingStore()
    private var now = Instant.parse("2026-01-01T00:00:00Z")
    private val filter = SessionFilter(SessionProperties(idleTimeout = 30.minutes, absoluteTimeout = 8.hours), store) { now }

    private fun request(sessionId: String? = null) = object : HttpRequest {
        override val method = HttpMethod.GET
        override val path = "/"
        override val headers = HttpHeaders().also { if (sessionId != null) it["Cookie"] = "VAXCER_SESSION=$sessionId" }
        override val queryParameters = emptyMap<String, List<String>>()
        override val pathVariables = emptyMap<String, String>()
        override val body = byteArrayOf()
    }

    /** Runs [handler] in a request and returns the `Set-Cookie` header. */
    private fun exchange(sessionId: String? = null, handler: suspend () -> Unit = {}): String? = runBlocking(RequestContext("test")) {
        filter.filter(request(sessionId)) { handler(); HttpResponse.ok("done") }.headers["Set-Cookie"]
    }

    private fun idOf(setCookie: String?): String = checkNotNull(setCookie).substringAfter("VAXCER_SESSION=").substringBefore(';')

    @Test
    fun `when the handler does not use the session then no session is loaded or created`() {
        assertNull(exchange(Session.newSessionId()))
        assertEquals(0, store.loads)
        assertTrue(store.data.isEmpty())
    }

    @Test
    fun `when the handler stores a value then the next request with the cookie reads it`() {
        val setCookie = exchange { currentSession()["note"] = "a=b&c\nd 한글" }
        assertEquals("Path=/; Secure; HttpOnly; SameSite=Lax", setCookie!!.substringAfter("; "))
        val id = idOf(setCookie)
        assertEquals(30.minutes, store.ttls[id])

        var note: String? = null
        assertNull(exchange(id) { note = currentSessionOrNull()?.get("note") })
        assertEquals("a=b&c\nd 한글", note)
    }

    @Test
    fun `when the session id is rotated then the values move to the new id and the old id is deleted`() {
        val id = idOf(exchange { currentSession()["user"] = "alice" })

        val newId = idOf(exchange(id) { currentSession().rotateId() })

        assertNotEquals(id, newId)
        assertEquals(setOf(newId), store.data.keys)
        var user: String? = null
        exchange(newId) { user = currentSession()["user"] }
        assertEquals("alice", user)
    }

    @Test
    fun `when the session is invalidated then the store entry and the cookie are removed`() {
        val id = idOf(exchange { currentSession()["user"] = "alice" })

        val setCookie = exchange(id) { currentSession().invalidate() }

        assertTrue(store.data.isEmpty())
        assertTrue(setCookie!!.startsWith("VAXCER_SESSION=; Max-Age=0"))
    }

    @Test
    fun `when the absolute timeout has passed then the session is deleted and a new one starts`() {
        val id = idOf(exchange { currentSession()["user"] = "alice" })
        now += (7.hours + 45.minutes).toJavaDuration()
        exchange(id) { currentSession() }
        assertEquals(15.minutes, store.ttls[id], "The time to live must not extend past the absolute timeout")

        now += 15.minutes.toJavaDuration()
        var user: String? = "unread"
        val newId = idOf(exchange(id) { user = currentSession()["user"] })

        assertNull(user)
        assertEquals(setOf(newId), store.data.keys)
    }

    @Test
    fun `when the cookie holds a value that is not a session id then the store is not read`() {
        var session: Session? = null
        exchange("../other-key") { session = currentSessionOrNull() }
        assertNull(session)
        assertEquals(0, store.loads)
    }

    @Test
    fun `when a held session is changed after it is saved then the change fails instead of being lost`() {
        var session: Session? = null
        exchange { session = currentSession() }
        assertFailsWith<IllegalStateException> { session!!["late"] = "value" }
    }

    @Test
    fun `when the session is used after it is saved then an error explains the order`() {
        var context: RequestContext? = null
        exchange { context = currentRequestContext() }
        val error = assertFailsWith<IllegalStateException> { runBlocking(context!!) { currentSession() } }
        assertTrue("already saved" in error.message!!)
    }
}
