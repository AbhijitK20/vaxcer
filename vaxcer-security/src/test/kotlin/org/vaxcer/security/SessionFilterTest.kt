package org.vaxcer.security

import org.vaxcer.runtime.RequestContext
import org.vaxcer.runtime.currentRequestContext
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.io.IOException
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
        val data = HashMap<String, Map<String, String>>()
        val ttls = HashMap<String, Duration>()
        var loads = 0
        var failNextLoad = false

        override suspend fun load(id: String): Map<String, String>? {
            loads++
            if (failNextLoad) {
                failNextLoad = false
                throw IOException("store unavailable")
            }
            return data[id]
        }
        override suspend fun create(id: String, values: Map<String, String>, ttl: Duration) {
            data[id] = values
            ttls[id] = ttl
        }
        override suspend fun update(id: String, changes: Map<String, String?>, ttl: Duration): Boolean {
            val values = data[id]?.toMutableMap() ?: return false
            for ((name, value) in changes) if (value == null) values.remove(name) else values[name] = value
            data[id] = values
            ttls[id] = ttl
            return true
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

    /** Runs [handler] in a request and returns the response. */
    private fun respond(sessionId: String? = null, response: HttpResponse = HttpResponse.ok("done"), handler: suspend () -> Unit = {}): HttpResponse =
        runBlocking(RequestContext("test")) { filter.filter(request(sessionId)) { handler(); response } }

    /** Runs [handler] in a request and returns the `Set-Cookie` header. */
    private fun exchange(sessionId: String? = null, handler: suspend () -> Unit = {}): String? = respond(sessionId, handler = handler).headers["Set-Cookie"]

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
    fun `when a request only reads the session then it extends the time to live and keeps changes of other requests`() {
        val id = idOf(exchange { currentSession()["cart"] = "1" })

        assertNull(exchange(id) {
            currentSession()["cart"]
            store.data[id] = store.data.getValue(id) + ("cart" to "2") // Another request saves first.
        })

        assertEquals("2", store.data.getValue(id)["cart"])
        assertEquals(30.minutes, store.ttls[id])
    }

    @Test
    fun `when another request deleted the session then a change does not bring it back`() {
        val id = idOf(exchange { currentSession()["user"] = "alice" })

        val setCookie = exchange(id) {
            currentSession()["cart"] = "1"
            store.data.remove(id) // Another request signs out first.
        }

        assertTrue(store.data.isEmpty())
        assertTrue(setCookie!!.startsWith("VAXCER_SESSION=; Max-Age=0"))
    }

    @Test
    fun `when the store fails to load then a later call in the same request loads again`() {
        val id = idOf(exchange { currentSession()["user"] = "alice" })
        store.failNextLoad = true

        var user: String? = null
        exchange(id) {
            assertFailsWith<IOException> { currentSessionOrNull() }
            user = currentSessionOrNull()?.get("user")
        }

        assertEquals("alice", user)
    }

    @Test
    fun `when the response depends on the session then shared caches must not store it`() {
        assertNull(respond().headers["Cache-Control"])
        assertEquals("private", respond { currentSessionOrNull() }.headers["Cache-Control"])

        fun cacheControl(value: String) =
            respond(response = HttpResponse.ok("done").also { it.headers["Cache-Control"] = value }) { currentSession() }.headers["Cache-Control"]
        assertEquals("no-store", cacheControl("no-store"))
        assertEquals("private, max-age=60", cacheControl("private, max-age=60"))
        assertEquals("private, max-age=60", cacheControl("public, max-age=60"))

        val shared = HttpResponse.ok("done")
        respond(response = shared) { currentSession() }
        assertTrue(shared.headers.getAll("Set-Cookie").isEmpty() && shared.headers["Cache-Control"] == null, "The handler's response must stay unchanged")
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
