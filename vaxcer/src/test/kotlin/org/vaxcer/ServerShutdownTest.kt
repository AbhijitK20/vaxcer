package org.vaxcer

import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ServerShutdownTest {
    @Test
    fun `interrupts retry only the wait and the caller regains its interrupt after cleanup`() {
        val shutdown = ServerShutdown { false }
        var attempts = 0
        val ready = CountDownLatch(0)
        try {
            shutdown.stop {
                shutdown.awaitUninterruptibly {
                    attempts++
                    if (attempts <= 2) Thread.currentThread().interrupt()
                    ready.await()
                }
                assertFalse(Thread.currentThread().isInterrupted)
            }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        assertEquals(3, attempts)
        shutdown.awaitTermination()
    }

    @Test
    fun `an event loop can return before shutdown finishes and a second stop does not repeat cleanup`() {
        val stopping = AtomicBoolean()
        var onLoop = true
        val shutdown = ServerShutdown(stopping) { onLoop }
        val returned = CountDownLatch(1)
        val caller = Thread.currentThread()
        var cleanupThread: Thread? = null
        var repeated = false

        try {
            shutdown.stop {
                if (returned.await(5, TimeUnit.SECONDS)) cleanupThread = Thread.currentThread()
            }
            assertTrue(stopping.get())
            assertFailsWith<IllegalStateException> { shutdown.awaitTermination() }
            onLoop = false
            shutdown.stop { repeated = true }
        } finally {
            returned.countDown()
        }
        shutdown.awaitTermination()

        assertNotSame(caller, assertNotNull(cleanupThread))
        assertFalse(repeated)
    }

    @Test
    fun `outside the event loop shutdown runs on the caller and signals termination even on failure`() {
        val shutdown = ServerShutdown { false }
        val caller = Thread.currentThread()
        val failure = IllegalStateException("Shutdown failed")

        val thrown = assertFailsWith<IllegalStateException> {
            shutdown.stop {
                assertSame(caller, Thread.currentThread())
                throw failure
            }
        }

        assertSame(failure, thrown)
        shutdown.awaitTermination()
        shutdown.stop { error("Shutdown ran twice") }
    }
}
