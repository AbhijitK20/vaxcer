package org.vaxcer

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.core.ApplicationWorker
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.netty.NettyHttpServer
import org.vaxcer.web.server.HttpServer
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

class VaxcerApplicationTest {
    private val events = mutableListOf<String>()
    private val container = mockk<VaxelContainer> {
        every { close() } answers { events += "close container" }
    }
    private val server = object : HttpServer {
        override val port = 0
        override var isRunning = true
        override fun start(): HttpServer = this
        override fun awaitTermination() {
            events += "server terminated"
        }
        override fun stop(gracePeriod: Duration) {
            events += "stop server"
            isRunning = false
        }
    }
    private val app = VaxcerApplication(container, server, Duration.ZERO, AtomicBoolean(false))

    private fun worker(name: String, failure: RuntimeException? = null) = object : ApplicationWorker {
        override fun start() {
            events += "start $name"
            if (failure != null) throw failure
        }

        override fun beginShutdown() {
            events += "quiesce $name"
        }

        override fun stop() {
            events += "stop $name"
        }
    }

    @Test
    fun `when the application stops twice then workers stop once in reverse startup order`() {
        app.startWorkers(listOf(worker("first"), worker("second")))
        app.stop()
        app.stop()

        assertEquals(listOf(
            "start first", "start second",
            "quiesce second", "quiesce first", "stop server", "server terminated",
            "stop second", "stop first", "close container",
        ), events)
    }

    @Test
    fun `an interrupted shutdown waits for server termination before closing application resources`() {
        val drainingServer = object : HttpServer by server {
            override fun awaitTermination() {
                if (Thread.interrupted()) {
                    events += "wait interrupted"
                    throw InterruptedException()
                }
                server.awaitTermination()
            }
        }
        val application = VaxcerApplication(container, drainingServer, Duration.ZERO, AtomicBoolean())
        application.startWorkers(listOf(worker("consumer")))
        try {
            Thread.currentThread().interrupt()
            application.stop()
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        application.awaitTermination()
        assertEquals(listOf(
            "start consumer", "quiesce consumer", "stop server", "wait interrupted",
            "server terminated", "stop consumer", "close container",
        ), events)
    }

    @Test
    fun `when the event loop requests shutdown then resources stay open until the server terminates`() {
        val stopping = AtomicBoolean()
        val draining = CountDownLatch(1)
        val drained = CountDownLatch(1)
        val caller = Thread.currentThread()
        var onLoop = true
        val netty = mockk<NettyHttpServer> {
            every { inEventLoop() } answers { Thread.currentThread() === caller && onLoop }
            every { stop(any()) } answers { events += "stop server" }
            every { awaitTermination() } answers {
                draining.countDown()
                if (drained.await(5, TimeUnit.SECONDS)) events += "server terminated"
            }
        }
        val application = VaxcerApplication(container, netty, Duration.ZERO, stopping)
        application.startWorkers(listOf(worker("consumer")))
        try {
            application.stop()
            assertTrue(stopping.get())
            assertFailsWith<IllegalStateException> { application.awaitTermination() }
            assertTrue(draining.await(5, TimeUnit.SECONDS))
            application.stop()
            assertEquals(listOf("start consumer", "quiesce consumer", "stop server"), events)
        } finally {
            drained.countDown()
        }
        onLoop = false
        application.awaitTermination()
        assertEquals(listOf(
            "start consumer", "quiesce consumer", "stop server",
            "server terminated", "stop consumer", "close container",
        ), events)
    }

    @Test
    fun `worker mode shuts down workers without accessing an HTTP server`() {
        val workerApp = VaxcerApplication(container, null, Duration.ZERO, AtomicBoolean(false))
        workerApp.startWorkers(listOf(worker("consumer")))
        assertEquals(null, workerApp.serverOrNull)
        assertFailsWith<IllegalStateException> { workerApp.server }
        workerApp.stop()
        workerApp.stop()
        assertEquals(listOf("start consumer", "quiesce consumer", "stop consumer", "close container"), events)
    }

    @Test
    fun `when a worker fails to start then shutdown includes that worker and skips later workers`() {
        val failure = IllegalStateException("failed to start")
        val thrown = assertFailsWith<IllegalStateException> {
            app.startWorkers(listOf(worker("ready"), worker("failed", failure), worker("pending")))
        }

        assertSame(failure, thrown)
        assertEquals(listOf(
            "start ready", "start failed",
            "quiesce failed", "quiesce ready", "stop server", "server terminated",
            "stop failed", "stop ready", "close container",
        ), events)
    }
}
