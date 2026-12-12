package io.vaxcer

import io.vaxcer.core.ApplicationWorker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlin.time.Duration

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
): ApplicationWorker = FixedDelayWorker(name, interval, initialDelay, Dispatchers.Default, task)

internal class FixedDelayWorker(
    name: String,
    private val interval: Duration,
    private val initialDelay: Duration,
    dispatcher: CoroutineDispatcher,
    task: suspend () -> Unit,
) : ScheduledWorker(name, dispatcher, "Fixed-delay worker '{}' failed", task) {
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
