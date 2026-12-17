package org.vaxcer

import org.vaxcer.core.ApplicationWorker
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.netty.NettyHttpServer
import org.vaxcer.web.server.HttpServer
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration

/** A running application. Closes container resources after stopping the workers and server. */
public class VaxcerApplication internal constructor(
    public val container: VaxelContainer,
    public val serverOrNull: HttpServer?,
    private val gracePeriod: Duration,
    /** Set when [stop] starts. The readiness endpoint then answers 503. */
    stopping: AtomicBoolean,
) {
    private val shutdown = ServerShutdown(stopping) { serverOrNull is NettyHttpServer && serverOrNull.inEventLoop() }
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

    public val environment: org.vaxcer.core.env.Environment get() = container.environment

    /** Stops the application. A call from the server's event loop starts shutdown on a separate thread and returns. */
    public fun stop(): Unit = shutdown.stop {
        val workers = startedWorkers.asReversed()
        try {
            workers.forEach { worker -> stopSafely(worker) { worker.beginShutdown() } }
            serverOrNull?.stop(gracePeriod)
            // A direct call to server.stop() may already be draining requests on another thread.
            shutdown.awaitUninterruptibly { serverOrNull?.awaitTermination() }
        } finally {
            workers.forEach { worker -> stopSafely(worker) { worker.stop() } }
            container.close()
        }
    }

    private inline fun stopSafely(worker: ApplicationWorker, action: () -> Unit) {
        try {
            action()
        } catch (e: Throwable) {
            LoggerFactory.getLogger(VaxcerApplication::class.java).warn("Failed to stop worker {}", worker.javaClass.name, e)
        }
    }

    /** Waits for the application to stop. Throws [IllegalStateException] on the server's event loop. */
    public fun awaitTermination(): Unit = shutdown.awaitTermination()

    internal fun installShutdownHook() {
        shutdown.installHook(::stop)
    }
}
