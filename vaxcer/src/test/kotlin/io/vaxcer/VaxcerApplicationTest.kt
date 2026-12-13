package io.vaxcer

import io.mockk.every
import io.mockk.mockk
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.web.server.HttpServer
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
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
        override fun awaitTermination() {}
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
            "quiesce second", "quiesce first", "stop server",
            "stop second", "stop first", "close container",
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
            "quiesce failed", "quiesce ready", "stop server",
            "stop failed", "stop ready", "close container",
        ), events)
    }
}
