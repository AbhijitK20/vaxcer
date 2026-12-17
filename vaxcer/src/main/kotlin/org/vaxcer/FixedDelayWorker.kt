package org.vaxcer

import org.vaxcer.core.ApplicationWorker
import org.vaxcer.core.JobLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Runs [task] after [initialDelay], then waits [interval] after each run completes.
 * Register the returned worker as a Vaxel. Each application instance runs its own worker.
 * A failed run is logged. Shutdown cancels the active run and waits for its cleanup.
 */
public fun fixedDelayWorker(
    name: String,
    interval: Duration,
    initialDelay: Duration = Duration.ZERO,
    task: suspend () -> Unit,
): ApplicationWorker = FixedDelayWorker(name, interval, initialDelay, Dispatchers.Default, null, task)

/**
 * Runs [task] like the overload without a lock, but a run starts only on the instance that acquires the [lock] named [name].
 * The other instances skip that run. The lock expires after [lockAtMostFor] and stays held for at least [lockAtLeastFor] after it was acquired.
 */
public fun fixedDelayWorker(
    name: String,
    interval: Duration,
    initialDelay: Duration = Duration.ZERO,
    lock: JobLock,
    lockAtMostFor: Duration = 10.minutes,
    lockAtLeastFor: Duration = Duration.ZERO,
    task: suspend () -> Unit,
): ApplicationWorker =
    FixedDelayWorker(name, interval, initialDelay, Dispatchers.Default, WorkerLock(lock, lockAtMostFor, lockAtLeastFor), task)

internal class FixedDelayWorker(
    name: String,
    private val interval: Duration,
    private val initialDelay: Duration,
    dispatcher: CoroutineDispatcher,
    lock: WorkerLock?,
    task: suspend () -> Unit,
) : ScheduledWorker(name, dispatcher, "Fixed-delay worker '{}' failed", lock, task) {
    init {
        require(interval.isFinite() && interval.isPositive()) { "Worker interval must be positive and finite" }
        require(initialDelay.isFinite() && !initialDelay.isNegative()) { "Worker initial delay must be non-negative and finite" }
    }

    override suspend fun runSchedule(runTask: suspend () -> Unit) {
        delay(initialDelay)
        while (true) {
            runTask()
            delay(interval)
        }
    }
}
