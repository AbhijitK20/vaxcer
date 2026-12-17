package org.vaxcer

import org.vaxcer.core.ApplicationWorker
import org.vaxcer.core.JobLock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toKotlinDuration

/**
 * Runs [task] at the minutes selected by a five-field cron [expression] in [zone] (UTC by default).
 * The fields are minute, hour, day of month, month, and day of week. Register the worker as a Vaxel.
 * Each application instance runs its own worker. Runs are serial. Missed minutes are skipped.
 * A failed run is logged. Shutdown cancels the active run and waits for its cleanup.
 */
public fun cronWorker(
    name: String,
    expression: String,
    zone: ZoneId = ZoneOffset.UTC,
    task: suspend () -> Unit,
): ApplicationWorker = CronWorker(name, expression, zone, Dispatchers.Default, Instant::now, null, task)

/**
 * Runs [task] like the overload without a lock, but a run starts only on the instance that acquires the [lock] named [name].
 * The other instances skip that run. The lock expires after [lockAtMostFor]. It stays held for at least [lockAtLeastFor]
 * after it was acquired, so that an instance whose clock is behind does not run the same occurrence again after a short run.
 */
public fun cronWorker(
    name: String,
    expression: String,
    zone: ZoneId = ZoneOffset.UTC,
    lock: JobLock,
    lockAtMostFor: kotlin.time.Duration = 10.minutes,
    lockAtLeastFor: kotlin.time.Duration = 30.seconds,
    task: suspend () -> Unit,
): ApplicationWorker = CronWorker(
    name, expression, zone, Dispatchers.Default, Instant::now, WorkerLock(lock, lockAtMostFor, lockAtLeastFor), task,
)

internal class CronWorker(
    private val name: String,
    private val expression: String,
    private val zone: ZoneId,
    dispatcher: CoroutineDispatcher,
    private val now: () -> Instant,
    lock: WorkerLock?,
    task: suspend () -> Unit,
) : ScheduledWorker(name, dispatcher, "Cron worker '{}' failed", lock, task) {
    private val schedule = CronSchedule.parse(expression)

    override suspend fun runSchedule(runTask: suspend () -> Unit) {
        var lastRun = Instant.MIN
        while (true) {
            lastRun = awaitNextRun(lastRun) ?: break
            runTask()
        }
        LoggerFactory.getLogger(CronWorker::class.java)
            .warn("Cron worker '{}' has no future occurrence for '{}' in {}", name, expression, zone)
    }

    private suspend fun awaitNextRun(lastRun: Instant): Instant? {
        fun nextAfter(instant: Instant): Instant? = schedule.nextAfter(maxOf(lastRun, instant), zone)

        var observed = now()
        var target = nextAfter(observed) ?: return null
        while (true) {
            // A coroutine timer measures elapsed time. Recheck the wall clock for clock changes.
            val remaining = Duration.between(observed, target).toKotlinDuration()
            delay(minOf(remaining, 1.minutes))
            val current = now()
            when {
                current < observed -> target = nextAfter(current) ?: return null
                // After a late wakeup, only the current minute is eligible.
                current >= target.plusSeconds(60) -> target = nextAfter(current.minusSeconds(60)) ?: return null
            }
            if (current >= target) return target
            observed = current
        }
    }
}
