package org.vaxcer.core

import kotlin.time.Duration

/**
 * Lets one application instance at a time hold a named lock, so that a scheduled task runs on one instance only.
 * Pass an implementation, such as `RedisJobLock` or `SqlJobLock`, to `fixedDelayWorker` or `cronWorker`.
 */
public interface JobLock {
    /**
     * Takes the lock [name] for [lockAtMostFor] unless another holder still has it.
     * Returns null when another holder has the lock. The lock expires after [lockAtMostFor] even if the holder stops.
     */
    public suspend fun tryLock(name: String, lockAtMostFor: Duration): JobLease?
}

/** A lock that [JobLock.tryLock] acquired. */
public fun interface JobLease {
    /**
     * Keeps the lock for [keepFor] from now, then frees it. A zero [keepFor] frees it at once.
     * Does nothing if the lock already expired and another holder took it.
     */
    public suspend fun release(keepFor: Duration)
}
