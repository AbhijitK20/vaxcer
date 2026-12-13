package io.vaxcer

import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.web.server.HttpServer
import org.slf4j.LoggerFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration

/** A running application. Closes container resources after stopping the workers and server. */
public class VaxcerApplication internal constructor(
    public val container: VaxelContainer,
    public val serverOrNull: HttpServer?,
    private val gracePeriod: Duration,
    /** Set when [stop] starts. The readiness endpoint then answers 503. */
    private val stopping: AtomicBoolean,
) {
    private val stopped = AtomicBoolean(false)
    private val terminated = CountDownLatch(1)
    private var shutdownHook: Thread? = null
    private val startedWorkers = mutableListOf<ApplicationWorker>()

    internal fun startWorkers(workers: List<ApplicationWorker>) {
        try {
            for (worker in workers) {
                startedWorkers += worker
                worker.start()
            }
        } catch (e: Throwable) {
            runCatching { stop() }.onFailure { e.addSuppressed(it) }
            throw e
        }
    }

    /** The running HTTP server. Use [serverOrNull] when the application can run in worker mode. */
    public val server: HttpServer get() = checkNotNull(serverOrNull) { "Worker mode has no HTTP server" }

    public val port: Int get() = server.port

    public val environment: io.vaxcer.core.env.Environment get() = container.environment

    public fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        stopping.set(true)
        val workers = startedWorkers.asReversed()
        try {
            workers.forEach { worker -> stopSafely(worker) { worker.beginShutdown() } }
            serverOrNull?.stop(gracePeriod)
        } finally {
            workers.forEach { worker -> stopSafely(worker) { worker.stop() } }
            container.close()
            shutdownHook?.let { hook ->
                if (Thread.currentThread() !== hook) runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
            }
            terminated.countDown()
        }
    }

    private inline fun stopSafely(worker: ApplicationWorker, action: () -> Unit) {
        try {
            action()
        } catch (e: Throwable) {
            LoggerFactory.getLogger(VaxcerApplication::class.java).warn("Failed to stop worker {}", worker.javaClass.name, e)
        }
    }

    public fun awaitTermination() {
        terminated.await()
    }

    internal fun installShutdownHook() {
        shutdownHook = Thread({ stop() }, "vaxcer-shutdown").also { Runtime.getRuntime().addShutdownHook(it) }
    }
}
