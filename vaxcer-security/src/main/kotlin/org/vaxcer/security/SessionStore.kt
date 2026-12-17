package org.vaxcer.security

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import java.util.concurrent.ConcurrentHashMap

/**
 * Stores session values by session ID. Values are strings by name. The empty name holds the creation time of the session.
 * Register a `SessionStore` Vaxel to replace the default [InMemorySessionStore].
 *
 * [SessionFilter] writes only the names that a request changed, so that concurrent requests of one client do not undo
 * each other's changes. A request that only reads the session extends its time to live with an empty [update].
 */
public interface SessionStore {
    /** Returns the values saved for [id], or null if the session is missing or its time to live has passed. */
    public suspend fun load(id: String): Map<String, String>?

    /** Saves a new session. The store must drop it when [ttl] passes without an [update]. [ttl] is positive. */
    public suspend fun create(id: String, values: Map<String, String>, ttl: Duration)

    /**
     * Applies [changes] to an existing session and restarts its time to live. A null value removes the name.
     * Returns false without a change if the session is missing or expired, so that a deleted session does not come back.
     * The check and the change must be atomic.
     */
    public suspend fun update(id: String, changes: Map<String, String?>, ttl: Duration): Boolean

    public suspend fun delete(id: String)
}

/** Keeps sessions in the memory of this process. Instances behind a load balancer do not share them. */
public class InMemorySessionStore internal constructor(private val time: TimeSource) : SessionStore {
    public constructor() : this(TimeSource.Monotonic)

    private class Entry(val values: Map<String, String>, val expiresAt: TimeMark)

    private val entries = ConcurrentHashMap<String, Entry>()

    @Volatile
    private var nextSweep = time.markNow() + SWEEP_INTERVAL

    override suspend fun load(id: String): Map<String, String>? {
        val entry = entries[id] ?: return null
        if (!entry.expiresAt.hasPassedNow()) return entry.values
        entries.remove(id, entry)
        return null
    }

    override suspend fun create(id: String, values: Map<String, String>, ttl: Duration) {
        sweep()
        entries[id] = Entry(values.toMap(), time.markNow() + ttl)
    }

    override suspend fun update(id: String, changes: Map<String, String?>, ttl: Duration): Boolean {
        var updated = false
        entries.computeIfPresent(id) { _, entry ->
            if (entry.expiresAt.hasPassedNow()) return@computeIfPresent null
            updated = true
            val values = entry.values.toMutableMap()
            for ((name, value) in changes) if (value == null) values.remove(name) else values[name] = value
            Entry(values, time.markNow() + ttl)
        }
        return updated
    }

    override suspend fun delete(id: String) {
        entries.remove(id)
    }

    internal val size: Int get() = entries.size

    // Removes sessions that no request reads again, so that they do not stay in memory.
    private fun sweep() {
        if (!nextSweep.hasPassedNow()) return
        nextSweep = time.markNow() + SWEEP_INTERVAL
        entries.values.removeIf { it.expiresAt.hasPassedNow() }
    }

    private companion object {
        val SWEEP_INTERVAL = 1.minutes
    }
}
