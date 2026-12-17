package org.vaxcer

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/** Runs shutdown once. An event loop must return to its work before its group can terminate. */
internal class ServerShutdown(
    private val stopping: AtomicBoolean = AtomicBoolean(),
    private val inEventLoop: () -> Boolean,
) {
    private val terminated = CountDownLatch(1)
    private var hook: Thread? = null
    private var interrupted = false

    val isStopping: Boolean get() = stopping.get()

    fun stop(action: () -> Unit) {
        if (!stopping.compareAndSet(false, true)) return
        if (inEventLoop()) {
            Thread({ finish(action) }, "vaxcer-shutdown").start()
        } else {
            finish(action)
        }
    }

    /** Only the thread running the shutdown action retries waits. Restore its interrupt after cleanup. */
    fun awaitUninterruptibly(wait: () -> Unit) {
        while (true) {
            try {
                return wait()
            } catch (_: InterruptedException) {
                interrupted = true
            }
        }
    }

    private fun finish(action: () -> Unit) {
        try {
            action()
        } finally {
            val thread = hook
            if (thread != null && thread !== Thread.currentThread()) {
                try {
                    Runtime.getRuntime().removeShutdownHook(thread)
                } catch (_: IllegalStateException) {
                    // The JVM has already started running its shutdown hooks.
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
            terminated.countDown()
        }
    }

    fun awaitTermination() {
        check(!inEventLoop()) { "Cannot wait for server termination on the server's event loop" }
        terminated.await()
    }

    fun installHook(stop: () -> Unit) {
        val thread = Thread({
            stop()
            // An event loop may already have started shutdown on another thread.
            awaitTermination()
        }, "vaxcer-shutdown")
        hook = thread
        Runtime.getRuntime().addShutdownHook(thread)
    }
}
