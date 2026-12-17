package org.vaxcer.netty

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.web.WebHandler
import org.vaxcer.web.routing.Router
import org.vaxcer.web.server.ServerConfig
import org.vaxcer.web.server.Transport
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NettyHttpServerTest {
    @Test
    fun `a concurrent stop waits for startup to finish even when transport selection fails`() {
        val config = mockk<ServerConfig> {
            every { blockedThreadThreshold } returns null
            every { maxConcurrentRequests } returns null
            every { ssl } returns null
            every { transport } returns Transport.NIO
        }
        val server = NettyHttpServer(config, WebHandler(Router(), mockk()))
        val stopped = CountDownLatch(1)
        val stopper = Thread {
            server.stop()
            stopped.countDown()
        }
        val failure = IllegalStateException("Transport unavailable")
        every { config.transport } answers {
            stopper.start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (server.isRunning && System.nanoTime() < deadline) Thread.yield()
            assertFalse(server.isRunning)
            assertFalse(stopped.await(100, TimeUnit.MILLISECONDS))
            throw failure
        }

        assertSame(failure, assertFailsWith<IllegalStateException> { server.start() })
        assertTrue(stopped.await(5, TimeUnit.SECONDS))
        server.awaitTermination()
    }
}
