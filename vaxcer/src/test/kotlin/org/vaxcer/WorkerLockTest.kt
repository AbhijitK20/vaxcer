package org.vaxcer

import org.vaxcer.core.JobLease
import org.vaxcer.core.JobLock
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class WorkerLockTest {
    /** Grants the lock once until it is released, and records the requested hold times. */
    private class SingleHolderLock : JobLock {
        var held = false
        val releases = mutableListOf<Duration>()

        override suspend fun tryLock(name: String, lockAtMostFor: Duration): JobLease? {
            if (held) return null
            held = true
            return JobLease { keepFor ->
                releases += keepFor
                held = false
            }
        }
    }

    @Test
    fun `when another holder has the lock then the task does not run`() = runBlocking {
        val store = SingleHolderLock().apply { held = true }
        var runs = 0

        assertFalse(WorkerLock(store, 1.minutes, Duration.ZERO).runLocked("cleanup") { runs++ })
        assertEquals(0, runs)
    }

    @Test
    fun `when the task finishes before lockAtLeastFor then the lease keeps the remaining time`() = runBlocking {
        val store = SingleHolderLock()

        assertTrue(WorkerLock(store, 1.minutes, 30.seconds).runLocked("cleanup") {})
        val keepFor = store.releases.single()
        assertTrue(keepFor in 29.seconds..30.seconds, "keepFor was $keepFor")
    }

    @Test
    fun `when the task fails then the lease is released and the failure propagates`() = runBlocking {
        val store = SingleHolderLock()

        assertFailsWith<IllegalStateException> { WorkerLock(store, 1.minutes, Duration.ZERO).runLocked("cleanup") { error("failed") } }
        assertEquals(listOf(Duration.ZERO), store.releases)
        assertFalse(store.held)
    }

    @Test
    fun `when lockAtLeastFor exceeds lockAtMostFor then the settings are rejected`() {
        assertFailsWith<IllegalArgumentException> { WorkerLock(SingleHolderLock(), 1.seconds, 2.seconds) }
    }
}
