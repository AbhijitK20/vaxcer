package org.vaxcer.cache

/** A lookup cache. Its implementation determines where values are stored and when they expire. */
public interface Cache<K : Any, V : Any> {
    /** Returns the current value, or null if it is missing or expired. */
    public suspend fun get(key: K): V?

    /** Returns a current value or loads one. The loader must not wait for its own lookup. */
    public suspend fun getOrLoad(key: K, load: suspend () -> V): V

    /** Invalidates the key, including an active fill. Returns true if a live stored value was removed. */
    public suspend fun invalidate(key: K): Boolean
}
