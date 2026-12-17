package org.vaxcer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class CronWorkerTest {
    @Test
    fun `a long failed task resumes at the next scheduled minute`() = runTest {
        val starts = mutableListOf<Long>()
        val worker = worker("* * * * *", now = { Instant.ofEpochMilli(10_000 + currentTime) }) {
            starts += currentTime
            delay(75.seconds)
            if (starts.size == 1) error("Task failed")
        }
        worker.start()
        advanceTimeBy(180_000)
        shutdown(worker)
        assertEquals(listOf(50_000L, 170_000L), starts)
    }

    @Test
    fun `a clock jump drops missed minutes and still runs in a matching minute`() = runTest {
        var offset = 0L
        val starts = mutableListOf<Instant>()
        val now = { Instant.ofEpochMilli(currentTime + offset) }
        val worker = worker("*/5 * * * *", now) { starts += now() }
        worker.start()
        advanceTimeBy(30_000)
        offset = 7 * 60_000L
        advanceTimeBy(31_000)
        offset = 13 * 60_000L + 500
        advanceTimeBy(60_000)
        shutdown(worker)
        assertEquals(listOf(Instant.ofEpochMilli(900_500)), starts)
    }

    @Test
    fun `turning the clock back cannot repeat a run`() = runTest {
        var offset = 0L
        val starts = mutableListOf<Instant>()
        val now = { Instant.ofEpochMilli(currentTime + offset) }
        val worker = worker("* * * * *", now) {
            starts += now()
            if (starts.size == 1) offset = -90_000L
        }
        worker.start()
        advanceTimeBy(211_000)
        shutdown(worker)
        assertEquals(listOf(Instant.ofEpochSecond(60), Instant.ofEpochSecond(120)), starts)
    }

    @Test
    fun `turning the clock back during a wait recalculates the target`() = runTest {
        var offset = 3_600_000L
        val starts = mutableListOf<Instant>()
        val now = { Instant.ofEpochMilli(currentTime + offset) }
        val worker = worker("5 * * * *", now) { starts += now() }
        worker.start()
        advanceTimeBy(30_000)
        offset = 0
        advanceTimeBy(271_000)
        shutdown(worker)
        assertEquals(listOf(Instant.ofEpochSecond(300)), starts)
    }

    @Test
    fun `an invalid schedule fails at registration`() {
        assertFailsWith<IllegalArgumentException> { cronWorker("cleanup", "61 * * * *") {} }
        assertFailsWith<IllegalArgumentException> { cronWorker(" ", "0 * * * *") {} }
    }

    private fun TestScope.worker(expression: String, now: () -> Instant, task: suspend () -> Unit): CronWorker =
        CronWorker("cleanup", expression, ZoneOffset.UTC, StandardTestDispatcher(testScheduler), now, null, task)

    private fun TestScope.shutdown(worker: CronWorker) {
        worker.beginShutdown()
        runCurrent()
        worker.stop()
    }
}
