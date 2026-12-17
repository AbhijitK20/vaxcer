package org.vaxcer.security

import org.vaxcer.runtime.RequestContext
import org.vaxcer.runtime.currentRequestContextOrNull
import org.vaxcer.web.http.Cookie
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.toJavaDuration
import kotlin.time.toKotlinDuration

/**
 * Server-side values for one client, kept between requests. Values are strings. Encode objects before you store them.
 *
 * vaxcer saves the session when the handler returns. Change it before the handler returns.
 * A change after that, for example while a streaming response is written, throws [IllegalStateException].
 * Concurrent requests of one client merge their changes by name. When two requests change the same name, the last one to finish wins.
 *
 * ```
 * @PostMapping("/cart")
 * suspend fun add(@RequestParam item: String): String {
 *     val session = currentSession()
 *     session["cart"] = listOfNotNull(session["cart"], item).joinToString(",")
 *     return "added"
 * }
 * ```
 */
public class Session internal constructor(
    id: String,
    internal val createdAt: Instant,
    values: Map<String, String>,
    /** The ID that the store holds, or null for a session that this request created. */
    internal val storedId: String?,
) {
    /** The session ID. [rotateId] changes it. */
    @Volatile
    public var id: String = id
        private set

    @Volatile
    internal var invalidated: Boolean = false
        private set

    /** Set after the filter saves the session. A later change would be lost, so it fails instead. */
    @Volatile
    internal var saved: Boolean = false

    private val values = ConcurrentHashMap(values)

    /** Names that this request set or removed. Only these are written back to the store. */
    private val changed = ConcurrentHashMap.newKeySet<String>()

    /** Names of the stored values. */
    public val names: Set<String> get() = values.keys.toSet()

    public operator fun get(name: String): String? = values[name]

    public operator fun set(name: String, value: String) {
        checkNotSaved()
        check(!invalidated) { "The session is invalidated. Call currentSession() to start a new session" }
        require(name.isNotEmpty()) { "A session value name must not be empty" }
        values[name] = value
        changed += name
    }

    public fun remove(name: String): String? {
        checkNotSaved()
        return values.remove(name)?.also { changed += name }
    }

    /**
     * Gives the session a new ID and keeps its values. vaxcer deletes the old ID and sends the new ID in the cookie.
     * Call it when the user signs in or out, so that an ID set before sign-in cannot be used after it (session fixation).
     */
    public fun rotateId() {
        checkNotSaved()
        id = newSessionId()
    }

    /** Deletes the session and its cookie. A later [currentSession] in the same request starts a new session. */
    public fun invalidate() {
        checkNotSaved()
        invalidated = true
        values.clear()
    }

    private fun checkNotSaved() = check(!saved) { "The session was already saved. Change it before the handler returns" }

    /** All values with the creation time under the empty name, for a new store entry. */
    internal fun snapshot(): Map<String, String> = values + (CREATED_AT to createdAt.toEpochMilli().toString())

    /** The values that this request changed. A null value removes the name. */
    internal fun changes(): Map<String, String?> = changed.associateWith { values[it] }

    internal companion object {
        private val random = SecureRandom()
        private val ID = Regex("[A-Za-z0-9_-]{43}")

        /** 256 random bits in URL-safe Base64 without padding. */
        fun newSessionId(): String = ByteArray(32).also(random::nextBytes).let(Base64.getUrlEncoder().withoutPadding()::encodeToString)

        fun isSessionId(value: String): Boolean = ID.matches(value)

        /** Returns null for data without a creation time, which [snapshot] did not write. */
        fun fromStore(id: String, data: Map<String, String>): Session? {
            val createdAt = data[CREATED_AT]?.toLongOrNull() ?: return null
            return Session(id, Instant.ofEpochMilli(createdAt), data - CREATED_AT, storedId = id)
        }

        private const val CREATED_AT = ""
    }
}

private const val SESSION_SCOPE_KEY = "org.vaxcer.security.session"

/** The session of the current request. Creates a session if the request has none. Throws if sessions are disabled. */
public suspend fun currentSession(): Session = sessionScope().get(create = true)!!

/** The session of the current request, or null if the request has none. Does not create a session. Throws if sessions are disabled. */
public suspend fun currentSessionOrNull(): Session? = sessionScope().get(create = false)

private suspend fun sessionScope(): SessionScope =
    currentRequestContextOrNull()?.get(SESSION_SCOPE_KEY) as? SessionScope
        ?: error("No HTTP session is available. Set vaxcer.session.enabled = true and call this function while a request is handled")

/** Loads, creates, and saves the session of one request. */
internal class SessionScope(
    private val requestedId: String?,
    private val store: SessionStore,
    private val properties: SessionProperties,
    private val now: () -> Instant,
) {
    private val mutex = Mutex()
    private var loaded = false
    private var session: Session? = null
    private val discarded = ArrayList<Session>()
    private var committed = false

    /** True if the handler asked for the session, so the response can depend on it. */
    var used = false
        private set

    fun attach(context: RequestContext) {
        context[SESSION_SCOPE_KEY] = this
    }

    suspend fun get(create: Boolean): Session? = mutex.withLock {
        check(!committed) { "The session was already saved. Use it before the handler returns" }
        used = true
        session?.takeIf { it.invalidated }?.let { discarded += it; session = null }
        if (!loaded) {
            session = requestedId?.let { load(it) }
            loaded = true // Only after a successful load, so that a store failure is retried.
        }
        if (session == null && create) session = Session(Session.newSessionId(), now(), emptyMap(), storedId = null)
        session
    }

    private suspend fun load(id: String): Session? {
        val session = store.load(id)?.let { Session.fromStore(id, it) } ?: return null
        if (now() < session.createdAt + properties.absoluteTimeout.toJavaDuration()) return session
        store.delete(id)
        return null
    }

    /** Saves the session if the request used it. Returns the cookie to send, or null if the cookie does not change. */
    suspend fun commit(): Cookie? = mutex.withLock {
        committed = true
        session?.saved = true
        val current = session?.takeUnless { it.invalidated }
        for (old in discarded + listOfNotNull(session)) {
            val storedId = old.storedId ?: continue
            if (old !== current || old.id != storedId) store.delete(storedId)
        }
        if (current == null) {
            val removed = discarded.isNotEmpty() || session != null
            return@withLock if (removed && requestedId != null) properties.expiredCookie() else null
        }
        val age = java.time.Duration.between(current.createdAt, now()).toKotlinDuration()
        val ttl = minOf(properties.idleTimeout, properties.absoluteTimeout - age).coerceAtLeast(1.milliseconds)
        if (current.storedId == current.id) {
            // A request that only read the session sends no changes and only extends the time to live.
            if (store.update(current.id, current.changes(), ttl)) return@withLock null
            // Another request deleted the session, for example at sign-out. Do not bring it back.
            return@withLock properties.expiredCookie()
        }
        store.create(current.id, current.snapshot(), ttl)
        properties.cookie(current.id)
    }
}
