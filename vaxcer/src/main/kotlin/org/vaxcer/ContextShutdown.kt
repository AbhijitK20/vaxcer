package org.vaxcer

import org.vaxcer.core.container.VaxelContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.seconds

/** Coordinates normal task completion with JVM shutdown. */
internal class ContextShutdown(private val container: VaxelContainer) : AutoCloseable {
    private var hook: Thread? = null
    private var closed = false

    fun install(task: Job) {
        val thread = Thread({ runBlocking { stop(task) } }, "vaxcer-shutdown")
        hook = thread
        Runtime.getRuntime().addShutdownHook(thread)
    }

    suspend fun stop(task: Job) {
        try {
            task.cancel()
            // The task might itself be waiting for System.exit to finish.
            if (withTimeoutOrNull(5.seconds) { task.join() } == null) {
                LoggerFactory.getLogger(ContextShutdown::class.java).warn("Timed out waiting for the application task to stop")
            }
        } finally {
            close()
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            container.close()
        } finally {
            val thread = hook
            if (thread != null && Thread.currentThread() !== thread) {
                try {
                    Runtime.getRuntime().removeShutdownHook(thread)
                } catch (_: IllegalStateException) {
                    // The JVM has already started running its shutdown hooks.
                }
            }
        }
    }
}
