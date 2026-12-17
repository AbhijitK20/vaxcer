package org.vaxcer.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

/**
 * Runs blocking code outside the event loop.
 *
 * A blocking call on an event-loop thread stalls every connection assigned to that loop.
 * Handlers annotated with `@Blocking` and [blocking] blocks run on this dispatcher.
 */
public object BlockingDispatcher {
    public const val DEFAULT_PARALLELISM: Int = 64

    @Volatile
    private var pool = WorkerPool(DEFAULT_PARALLELISM, null, null)

    /**
     * Queue limits and worker metrics apply to submissions with a cancellable [Job].
     * Raw tasks submitted through `dispatcher.asExecutor().execute(...)` have no job. They share the worker
     * parallelism limit and can delay coroutines, but the queue limits and metrics exclude them.
     */
    public val dispatcher: CoroutineDispatcher get() = pool

    /** Call once during application startup. */
    public fun configure(parallelism: Int): Unit = configure(parallelism, null, null)

    /** Null limits leave the queue unbounded. Set [maxPending] to zero to reject work when all workers are busy. */
    public fun configure(parallelism: Int, maxPending: Int?, queueTimeout: Duration?) {
        require(parallelism > 0) { "parallelism must be at least 1: $parallelism" }
        require(maxPending == null || maxPending >= 0) { "maxPending must be nonnegative: $maxPending" }
        require(queueTimeout == null || queueTimeout.isPositive()) { "queueTimeout must be positive: $queueTimeout" }
        pool = WorkerPool(parallelism, maxPending, queueTimeout)
    }

    /** Observes subsequent submissions to the current pool. */
    public fun observe(observer: BlockingWorkerObserver) {
        pool.observer.set(observer)
    }

    /** Removes this observer only if the current pool still uses it. */
    public fun stopObserving(observer: BlockingWorkerObserver) {
        pool.observer.compareAndSet(observer, null)
    }
}

/** Runs [block] on the blocking worker pool and returns its result. */
public suspend fun <T> blocking(block: () -> T): T =
    withContext(BlockingDispatcher.dispatcher) { block() }

/** Receives worker activity on the submitting and worker threads. Callbacks must not block. */
public interface BlockingWorkerObserver {
    public fun running(delta: Int)
    public fun pending(delta: Int)
    public fun waited(elapsedNanos: Long)
    public fun rejected(timedOut: Boolean)
}

/** The blocking worker queue was full or the wait for a worker expired. */
public class BlockingWorkerRejectedException internal constructor(timedOut: Boolean) :
    CancellationException(if (timedOut) "Blocking worker queue timed out" else "Blocking worker queue is full")

/** One permit covers one execution segment. Suspending releases it, including when a stream waits for socket capacity. */
private class WorkerPool(parallelism: Int, private val maxPending: Int?, private val queueTimeout: Duration?) : CoroutineDispatcher() {
    val observer = AtomicReference<BlockingWorkerObserver?>()
    private val workers = Dispatchers.IO.limitedParallelism(parallelism)
    private val permits = Semaphore(parallelism)
    private val pending = AtomicInteger()

    // yield() submits the continuation before its current segment has released the permit.
    // Another worker could run the continuation immediately, so defer submission to this worker's finally.
    private class Segment {
        var afterRelease: Runnable? = null
    }

    private val current = if (maxPending != null) ThreadLocal<Segment>() else null

    @OptIn(InternalCoroutinesApi::class)
    override fun dispatchYield(context: CoroutineContext, block: Runnable) {
        val segment = current?.get()
        if (segment == null || segment.afterRelease != null) return dispatch(context, block)
        segment.afterRelease = Runnable { dispatch(context, block) }
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val metrics = observer.get()
        if (metrics == null && maxPending == null && queueTimeout == null) return workers.dispatch(context, block)
        // A raw Runnable has no cancellable job. Keep it on the same limited dispatcher.
        val job = context[Job]
        if (job == null || job === NonCancellable) return workers.dispatch(context, block)
        if (!job.isActive) return Dispatchers.IO.dispatch(context, block)
        if (permits.tryAcquire()) return execute(context, block, metrics)
        if (pending.incrementAndGet() > (maxPending ?: Int.MAX_VALUE)) {
            pending.decrementAndGet()
            return reject(context, block, metrics, timedOut = false)
        }

        val started = System.nanoTime()
        metrics.record { pending(1) }
        // Wait as a child of the submitted job. Cancellation removes the waiter without needing a free worker.
        CoroutineScope(job).launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            var acquired = false
            val ready = try {
                if (queueTimeout == null) {
                    permits.acquire()
                    true
                } else withTimeoutOrNull(queueTimeout) {
                    permits.acquire()
                    acquired = true // The timeout can win after acquire returns.
                    System.nanoTime() - started < queueTimeout.inWholeNanoseconds
                } == true
            } catch (_: CancellationException) {
                false
            } finally {
                pending.decrementAndGet()
                metrics.record { pending(-1) }
                metrics.record { waited(System.nanoTime() - started) }
            }
            if (ready) {
                execute(context, block, metrics)
            } else {
                if (acquired) permits.release()
                if (job.isActive) reject(context, block, metrics, timedOut = true)
                else Dispatchers.IO.dispatch(context, block)
            }
        }
    }

    private fun execute(context: CoroutineContext, block: Runnable, metrics: BlockingWorkerObserver?) {
        workers.dispatch(context) {
            val segment = current?.let { Segment().also(it::set) }
            metrics.record { running(1) }
            try {
                block.run()
            } finally {
                current?.remove()
                metrics.record { running(-1) }
                permits.release()
                segment?.afterRelease?.run()
            }
        }
    }

    private fun reject(context: CoroutineContext, block: Runnable, metrics: BlockingWorkerObserver?, timedOut: Boolean) {
        metrics.record { rejected(timedOut) }
        // A dispatcher must resume the cancelled continuation so its caller can unwind and run finally blocks.
        context.job.cancel(BlockingWorkerRejectedException(timedOut))
        Dispatchers.IO.dispatch(context, block)
    }

    private inline fun BlockingWorkerObserver?.record(action: BlockingWorkerObserver.() -> Unit) {
        if (this == null) return
        try {
            action()
        } catch (failure: Throwable) {
            LoggerFactory.getLogger(WorkerPool::class.java).warn("Blocking worker observer failed", failure)
        }
    }
}
