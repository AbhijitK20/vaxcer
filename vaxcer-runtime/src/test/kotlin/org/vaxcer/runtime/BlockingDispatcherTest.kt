package org.vaxcer.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class BlockingDispatcherTest {
    private val metrics = Metrics()

    @AfterEach
    fun reset() {
        BlockingDispatcher.configure(BlockingDispatcher.DEFAULT_PARALLELISM)
    }

    @Test
    fun `a full queue rejects work and cancellation frees the waiting slot`() = runBlocking {
        BlockingDispatcher.configure(1, 1, null)
        BlockingDispatcher.observe(metrics)
        occupyWorker {
            val cancelled = async(start = CoroutineStart.UNDISPATCHED) { blocking { error("Cancelled work ran") } }
            assertEquals(1, metrics.running.get())
            assertEquals(1, metrics.pending.get())
            assertFailsWith<BlockingWorkerRejectedException> { blocking { error("Rejected work ran") } }
            assertEquals(1, metrics.full.get())
            cancelled.cancelAndJoin()
            assertEquals(0, metrics.pending.get())
            val next = async(start = CoroutineStart.UNDISPATCHED) { blocking { 42 } }
            assertEquals(1, metrics.pending.get())
            next
        }.let { assertEquals(42, it.await()) }
        assertEquals(2, metrics.waits.get())
    }

    @Test
    fun `queue timeout removes the waiting job while the running job keeps its worker`() = runBlocking {
        BlockingDispatcher.configure(1, null, 50.milliseconds)
        BlockingDispatcher.observe(metrics)
        occupyWorker {
            assertFailsWith<BlockingWorkerRejectedException> {
                withContext(BlockingDispatcher.dispatcher) { error("Expired work ran") }
            }
            assertEquals(1, metrics.timedOut.get())
            assertEquals(1, metrics.running.get())
            assertEquals(0, metrics.pending.get())
            assertEquals(1, metrics.waits.get())
        }
        assertEquals(42, blocking { 42 })
    }

    @Test
    fun `a suspended handler releases its worker and a nested call reuses it`() = runBlocking {
        BlockingDispatcher.configure(1, 1, null)
        BlockingDispatcher.observe(metrics)
        val suspended = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val handler = async(BlockingDispatcher.dispatcher) {
            suspended.complete(Unit)
            resume.await()
            blocking { 42 }
        }
        suspended.await()
        assertEquals(1, blocking { metrics.running.get() })
        resume.complete(Unit)
        assertEquals(42, handler.await())
    }

    @Test
    fun `cancelling a queued resumption runs its cleanup while the worker is busy`() = runBlocking {
        BlockingDispatcher.configure(1, 1, null)
        BlockingDispatcher.observe(metrics)
        val paused = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var cleaned = false
        val handler = async(BlockingDispatcher.dispatcher) {
            try {
                paused.complete(Unit)
                resume.await()
                error("Cancelled resumption ran")
            } finally {
                cleaned = true
            }
        }
        paused.await()
        occupyWorker {
            resume.complete(Unit)
            assertEquals(1, metrics.pending.get())
            handler.cancelAndJoin()
            assertTrue(cleaned)
            assertEquals(0, metrics.pending.get())
            assertEquals(0, metrics.timedOut.get())
        }
    }

    @Test
    fun `yielding workers can resume within the concurrency limit even with a bounded queue`() = runBlocking {
        for (limit in listOf(0, 1)) {
            BlockingDispatcher.configure(2, limit, null)
            BlockingDispatcher.observe(metrics)
            val tasks = List(2) {
                async(BlockingDispatcher.dispatcher) {
                    repeat(100) {
                        yield()
                        coroutineScope { yield() }
                        assertTrue(metrics.running.get() in 1..2)
                    }
                }
            }
            tasks.forEach { it.await() }
            assertEquals(0, metrics.full.get())
        }
    }

    @Test
    fun `zero pending rejects work immediately and a nested call does not queue`() = runBlocking {
        BlockingDispatcher.configure(1, 0, null)
        BlockingDispatcher.observe(metrics)
        occupyWorker {
            assertFailsWith<BlockingWorkerRejectedException> { blocking { error("Rejected work ran") } }
            assertEquals(0, metrics.waits.get())
        }
    }

    private suspend fun <T> occupyWorker(block: suspend () -> T): T = withTimeout(5.seconds) {
        coroutineScope {
            val started = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val worker = async(BlockingDispatcher.dispatcher) {
                blocking {
                    started.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
            try {
                started.await()
                block()
            } finally {
                release.countDown()
                worker.await()
            }
        }
    }

    private class Metrics : BlockingWorkerObserver {
        val running = AtomicInteger()
        val pending = AtomicInteger()
        val waits = AtomicInteger()
        val timedOut = AtomicInteger()
        val full = AtomicInteger()

        override fun running(delta: Int) { running.addAndGet(delta) }
        override fun pending(delta: Int) { pending.addAndGet(delta) }
        override fun waited(elapsedNanos: Long) { waits.incrementAndGet() }
        override fun rejected(timedOut: Boolean) { (if (timedOut) this.timedOut else full).incrementAndGet() }
    }
}
