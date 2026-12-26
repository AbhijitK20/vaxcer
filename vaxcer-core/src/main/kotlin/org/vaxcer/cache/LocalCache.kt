package org.vaxcer.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.util.concurrent.RejectedExecutionException
import kotlin.time.Duration
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The cache has no free slot for a new load. */
public class CacheLoadRejectedException internal constructor(limit: Int) :
    RejectedExecutionException("The cache already has $limit active loads")

/**
 * An in-memory cache local to this instance. Each value expires [ttl] after it is stored.
 * Reads keep the original expiration. At [maxEntries], a new key displaces the oldest stored entry.
 * By default, different keys can load concurrently without a limit.
 */
public class LocalCache<K : Any, V : Any> internal constructor(
    private val maxEntries: Int,
    private val ttl: Duration,
    private val timeSource: TimeSource,
    private val maxConcurrentLoads: Int,
) {
    internal constructor(maxEntries: Int, ttl: Duration, timeSource: TimeSource) :
        this(maxEntries, ttl, timeSource, Int.MAX_VALUE)

    public constructor(maxEntries: Int, ttl: Duration) : this(maxEntries, ttl, TimeSource.Monotonic)

    /** Limits this cache to [maxConcurrentLoads] active loaders. Hits and callers sharing a load need no slot. */
    public constructor(maxEntries: Int, ttl: Duration, maxConcurrentLoads: Int) :
        this(maxEntries, ttl, TimeSource.Monotonic, maxConcurrentLoads)

    init {
        require(maxEntries > 0) { "Cache maxEntries must be positive" }
        require(ttl.isPositive() && ttl.isFinite()) { "Cache TTL must be positive and finite" }
        require(maxConcurrentLoads > 0) { "Cache maxConcurrentLoads must be positive" }
    }

    private class Entry<V>(val value: V, val writtenAt: TimeMark)

    /** One load that its callers share until it succeeds or fails. Each caller waits for its own turn. */
    private class PendingLoad<V>(
        /** The caller that runs its loader, or null after the load finishes. */
        var loader: CompletableDeferred<V?>?,
    ) {
        /** The callers that joined, longest wait first. A turn completes with the result, or with null to run the loader. */
        val waiters = LinkedHashSet<CompletableDeferred<V?>>()
    }

    private val entries = LinkedHashMap<K, Entry<V>>()
    private val pendingLoads = HashMap<K, PendingLoad<V>>()
    // Invalidation detaches the result but does not stop the loader.
    private var activeLoads = 0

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
     * If the first caller is cancelled, the caller that has waited longest runs its own [load] in the same slot and the others await that result.
     * The loader must not wait for its own result through another call to this cache.
     * @throws CacheLoadRejectedException if a new load would exceed the limit. The cache does not queue loads.
     */
    public suspend fun getOrLoad(key: K, load: suspend () -> V): V {
        val turn = CompletableDeferred<V?>()
        val pending = synchronized(entries) {
            liveValue(key)?.let { return it }
            pendingLoads[key]?.also { it.waiters += turn } ?: run {
                if (activeLoads >= maxConcurrentLoads) throw CacheLoadRejectedException(maxConcurrentLoads)
                activeLoads++
                turn.complete(null)
                PendingLoad(turn).also { pendingLoads[key] = it }
            }
        }
        try {
            return turn.await() ?: runLoad(key, pending, load)
        } finally {
            // A cancelled caller passes the load on, even if it was cancelled before its loader started.
            val next = synchronized(entries) {
                pending.waiters.remove(turn)
                if (pending.loader === turn) {
                    pending.waiters.firstOrNull().also { if (it == null) finish(key, pending) else pending.loader = it }
                } else {
                    null
                }
            }
            next?.complete(null)
        }
    }

    private suspend fun runLoad(key: K, pending: PendingLoad<V>, load: suspend () -> V): V {
        val context = currentCoroutineContext()
        val loaded: V
        val waiters: List<CompletableDeferred<V?>>
        try {
            context.ensureActive()
            loaded = load()
            context.ensureActive()
            synchronized(entries) {
                waiters = pending.waiters.toList()
                if (finish(key, pending)) {
                    if (entries.size == maxEntries) entries.remove(entries.keys.first())
                    entries[key] = Entry(loaded, timeSource.markNow())
                }
            }
        } catch (failure: Throwable) {
            if (context.isActive) {
                val failed = synchronized(entries) { pending.waiters.toList().also { finish(key, pending) } }
                failed.forEach { it.completeExceptionally(failure) }
            }
            throw failure
        }
        waiters.forEach { it.complete(loaded) }
        return loaded
    }

    /** Frees the slot. Returns false if an invalidation has already detached the load. */
    private fun finish(key: K, pending: PendingLoad<V>): Boolean {
        pending.loader = null
        activeLoads--
        return pendingLoads.remove(key, pending)
    }

    /**
     * Removes the key and returns true if its stored value was live.
     * Callers already loading or waiting can receive the old result. The old loader keeps its slot until it exits.
     * Future lookups start fresh if a slot is available.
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
