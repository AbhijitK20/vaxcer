package org.vaxcer.runtime

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import org.slf4j.LoggerFactory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Detects code that runs too long on an event-loop thread.
 *
 * Records when a coroutine starts or resumes on the event loop.
 * If it runs longer than [threshold] without suspending, the monitor thread calls [onBlocked] with its current stack trace.
 * Time spent waiting in the event-loop queue does not count toward the threshold.
 *
 * Reports at most once per execution segment.
 */
public class BlockingMonitor(
    public val threshold: Duration = DEFAULT_THRESHOLD,
    private val onBlocked: (BlockedThreadEvent) -> Unit = ::logBlocked,
) : AutoCloseable {
    init {
        require(threshold.isPositive()) { "threshold must be positive: $threshold" }
    }

    private class ThreadState(val thread: Thread) {
        @Volatile
        var startedAt: Long = 0L

        @Volatile
        var reportedFor: Long = 0L
    }

    private val states = CopyOnWriteArrayList<ThreadState>()
    private val local = ThreadLocal.withInitial { ThreadState(Thread.currentThread()).also { states += it } }
    private val thresholdNanos = threshold.inWholeNanoseconds

    @Volatile
    private var running = true

    private val watchdog = Thread(::watch, "vaxcer-blocked-thread-checker").apply {
        isDaemon = true
        start()
    }

    /** Monitors [block]. For nested calls, measures only the outermost block. */
    public inline fun <T> monitored(block: () -> T): T {
        val token = enter()
        try {
            return block()
        } finally {
            exit(token)
        }
    }

    /** @suppress Used by [monitored]. */
    @PublishedApi
    internal fun enter(): Boolean {
        val state = local.get()
        if (state.startedAt != 0L) return false
        state.startedAt = System.nanoTime()
        return true
    }

    /** @suppress Used by [monitored]. */
    @PublishedApi
    internal fun exit(outermost: Boolean) {
        if (outermost) local.get().startedAt = 0L
    }

    /** Monitors each coroutine execution segment dispatched by [delegate]. */
    public fun wrap(delegate: CoroutineDispatcher): CoroutineDispatcher = MonitoredDispatcher(delegate, this)

    private fun watch() {
        val interval = maxOf(10L, threshold.inWholeMilliseconds / 4)
        while (running) {
            try {
                TimeUnit.MILLISECONDS.sleep(interval)
            } catch (e: InterruptedException) {
                return
            }
            val now = System.nanoTime()
            for (state in states) {
                val started = state.startedAt
                if (started == 0L || state.reportedFor == started) continue
                val elapsed = now - started
                if (elapsed < thresholdNanos) continue
                state.reportedFor = started
                val event = BlockedThreadEvent(state.thread, elapsed.toDuration(), state.thread.stackTrace)
                try {
                    onBlocked(event)
                } catch (e: Throwable) {
                    log.warn("Blocking monitor callback failed", e)
                }
            }
        }
    }

    override fun close() {
        running = false
        watchdog.interrupt()
    }

    private class MonitoredDispatcher(
        private val delegate: CoroutineDispatcher,
        private val monitor: BlockingMonitor,
    ) : CoroutineDispatcher() {
        override fun isDispatchNeeded(context: CoroutineContext): Boolean = delegate.isDispatchNeeded(context)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            delegate.dispatch(context, Runnable { monitor.monitored { block.run() } })
        }

        override fun toString(): String = "Monitored($delegate)"
    }

    public companion object {
        public val DEFAULT_THRESHOLD: Duration = 200.milliseconds
        private val log = LoggerFactory.getLogger(BlockingMonitor::class.java)

        private fun Long.toDuration(): Duration = (this / 1_000_000).milliseconds

        /** Logs a warning with the blocked thread's stack trace. */
        public fun logBlocked(event: BlockedThreadEvent) {
            log.warn(
                "Event-loop thread '{}' has been blocked for at least {}. Move blocking code to @Blocking or blocking { }",
                event.thread.name,
                event.blockedFor,
                event.asException(),
            )
        }
    }
}

public class BlockedThreadEvent(
    public val thread: Thread,
    public val blockedFor: Duration,
    public val stackTrace: Array<StackTraceElement>,
) {
    /** Carries the sampled stack trace for logging. */
    public fun asException(): Throwable =
        BlockedThreadException("Thread '${thread.name}' has been running here for $blockedFor").also { it.stackTrace = stackTrace }
}

public class BlockedThreadException internal constructor(message: String) : RuntimeException(message)
