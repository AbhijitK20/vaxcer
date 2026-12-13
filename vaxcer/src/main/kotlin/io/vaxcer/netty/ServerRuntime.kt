package io.vaxcer.netty

import io.netty.channel.EventLoop
import io.netty.channel.EventLoopGroup
import io.vaxcer.runtime.BlockingMonitor
import io.vaxcer.runtime.REQUEST_ID_MDC_KEY
import io.vaxcer.runtime.RequestContext
import io.vaxcer.web.HttpServerObserver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.slf4j.MDCContext
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/** Coroutine execution context shared by a server's requests. */
internal class ServerRuntime(
    val monitor: BlockingMonitor?,
    private val maxConcurrentRequests: Int? = null,
    private val observer: HttpServerObserver? = null,
) {
    val scope = CoroutineScope(SupervisorJob())

    private val dispatchers = ConcurrentHashMap<EventLoop, CoroutineDispatcher>()
    private val lagSamplers = mutableListOf<ScheduledFuture<*>>()
    private val activeRequests = AtomicInteger()
    private val requestCounter = AtomicLong()
    private val idPrefix = Integer.toHexString((System.nanoTime() xor System.currentTimeMillis()).toInt())

    /**
     * Creates one dispatcher per event loop. Closing the dispatcher would also shut down the event loop.
     * When blocking detection is enabled, measures each segment between coroutine suspensions.
     */
    fun dispatcherFor(eventLoop: EventLoop): CoroutineDispatcher =
        dispatchers.computeIfAbsent(eventLoop) { loop ->
            val raw = loop.asCoroutineDispatcher()
            monitor?.wrap(raw) ?: raw
        }

    /** Creates the request coroutine context with the event-loop dispatcher, request context, and request ID in the MDC. */
    fun requestContext(eventLoop: EventLoop, requestId: String): CoroutineContext =
        dispatcherFor(eventLoop) + RequestContext(requestId) + MDCContext(mapOf(REQUEST_ID_MDC_KEY to requestId))

    fun nextRequestId(): String = "$idPrefix-${requestCounter.incrementAndGet()}"

    fun startLagSamplers(worker: EventLoopGroup, nanoTime: () -> Long = System::nanoTime) {
        val interval = observer?.eventLoopLagInterval ?: return
        if (!interval.isPositive()) return
        val delay = interval.inWholeNanoseconds
        worker.forEachIndexed { index, loop ->
            // A fixed delay avoids a burst of catch-up tasks after a stall.
            var due = nanoTime() + delay
            lagSamplers += loop.scheduleWithFixedDelay({
                val lag = (nanoTime() - due).coerceAtLeast(0L)
                observe { eventLoopLag(index, lag) }
                due = nanoTime() + delay
            }, delay, delay, TimeUnit.NANOSECONDS)
        }
    }

    fun stopLagSamplers() {
        lagSamplers.forEach { it.cancel(false) }
        lagSamplers.clear()
    }

    /** A pipelined request cannot send its 503 until the previous response has finished. */
    fun rejectIfFull(): Boolean {
        if (maxConcurrentRequests == null || activeRequests.get() < maxConcurrentRequests) return false
        observe { requestRejected() }
        return true
    }

    /** Reserve before the handler starts. The final write can outlive the handler coroutine. */
    fun tryAcquire(): Boolean {
        if (maxConcurrentRequests == null) {
            activeRequests.incrementAndGet()
        } else {
            while (true) {
                val count = activeRequests.get()
                if (count >= maxConcurrentRequests) {
                    observe { requestRejected() }
                    return false
                }
                if (activeRequests.compareAndSet(count, count + 1)) break
            }
        }
        observe { activeRequests(1) }
        return true
    }

    fun release() {
        activeRequests.decrementAndGet()
        observe { activeRequests(-1) }
    }

    inline fun observe(action: HttpServerObserver.() -> Unit) {
        try {
            observer?.action()
        } catch (e: Exception) {
            LoggerFactory.getLogger(ServerRuntime::class.java).warn("HTTP server observer callback failed", e)
        }
    }

    val active: Int get() = activeRequests.get()
}
