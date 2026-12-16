package io.vaxcer.security

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import java.util.concurrent.ConcurrentHashMap

/**
 * Stores encoded sessions by session ID. [SessionFilter] encodes and decodes the session data.
 * Register a `SessionStore` Vaxel to replace the default [InMemorySessionStore].
 */
public interface SessionStore {
    /** Returns the data saved for [id], or null if it is missing or its time to live has passed. */
    public suspend fun load(id: String): String?

    /** Saves [data] for [id]. The store must drop the data when [ttl] passes without another save. [ttl] is positive. */
    public suspend fun save(id: String, data: String, ttl: Duration)

    public suspend fun delete(id: String)
}

/** Keeps sessions in the memory of this process. Instances behind a load balancer do not share them. */
public class InMemorySessionStore internal constructor(private val time: TimeSource) : SessionStore {
    public constructor() : this(TimeSource.Monotonic)

    private class Entry(val data: String, val expiresAt: TimeMark)

    private val entries = ConcurrentHashMap<String, Entry>()

    @Volatile
    private var nextSweep = time.markNow() + SWEEP_INTERVAL

    override suspend fun load(id: String): String? {
        val entry = entries[id] ?: return null
        if (!entry.expiresAt.hasPassedNow()) return entry.data
        entries.remove(id, entry)
        return null
    }

    override suspend fun save(id: String, data: String, ttl: Duration) {
        sweep()
        entries[id] = Entry(data, time.markNow() + ttl)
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
