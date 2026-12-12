package io.vaxcer.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * An in-memory cache local to this instance. Each value expires [ttl] after it is stored.
 * Reads keep the original expiration. At [maxEntries], a new key displaces the oldest stored entry.
 */
public class LocalCache<K : Any, V : Any> internal constructor(
    private val maxEntries: Int,
    private val ttl: Duration,
    private val timeSource: TimeSource,
) {
    public constructor(maxEntries: Int, ttl: Duration) : this(maxEntries, ttl, TimeSource.Monotonic)

    init {
        require(maxEntries > 0) { "Cache maxEntries must be positive" }
        require(ttl.isPositive() && ttl.isFinite()) { "Cache TTL must be positive and finite" }
    }

    private class Entry<V>(val value: V, val writtenAt: TimeMark)

    private val entries = LinkedHashMap<K, Entry<V>>()
    private val pendingLoads = HashMap<K, CompletableDeferred<V>>()

    /** Returns a suspending view that shares this instance's entries and pending loads. */
    public fun asCache(): Cache<K, V> = object : Cache<K, V> {
        override suspend fun get(key: K): V? = this@LocalCache.get(key)

        override suspend fun getOrLoad(key: K, load: suspend () -> V): V = this@LocalCache.getOrLoad(key, load)

        override suspend fun invalidate(key: K): Boolean = this@LocalCache.invalidate(key)
    }

    /** Returns the current value, or null if the key is missing or expired. */
    public fun get(key: K): V? = synchronized(entries) { liveValue(key) }

    /**
     * Returns the current value or runs [load] in the first caller's coroutine.
     * Other callers for the same key await its value or failure. Cancelling a waiter affects only that waiter.
     * The loader must not wait for its own result through another call to this cache.
     */
    public suspend fun getOrLoad(key: K, load: suspend () -> V): V {
        var startsLoad = false
        val result = synchronized(entries) {
            liveValue(key)?.let { return it }
            pendingLoads.getOrPut(key) {
                startsLoad = true
                CompletableDeferred()
            }
        }
        if (!startsLoad) return result.await()

        try {
            val context = currentCoroutineContext()
            context.ensureActive()
            val loaded = load()
            context.ensureActive()
            synchronized(entries) {
                if (pendingLoads.remove(key, result)) {
                    if (entries.size == maxEntries) entries.remove(entries.keys.first())
                    entries[key] = Entry(loaded, timeSource.markNow())
                }
            }
            result.complete(loaded)
            return loaded
        } catch (failure: Throwable) {
            synchronized(entries) { pendingLoads.remove(key, result) }
            result.completeExceptionally(failure)
            throw failure
        }
    }

    /**
     * Removes the key and returns true if its stored value was live.
     * Callers already loading or waiting can receive the old result. Future lookups start fresh.
     */
    public fun invalidate(key: K): Boolean = synchronized(entries) {
        pendingLoads.remove(key)
        val removed = entries.remove(key)
        removed != null && removed.writtenAt.elapsedNow() < ttl
    }

    private fun liveValue(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.writtenAt.elapsedNow() < ttl) return entry.value
        entries.remove(key)
        return null
    }
}
