package org.vaxcer.netty

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.netty.channel.embedded.EmbeddedChannel
import org.vaxcer.web.HttpServerObserver
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

class EventLoopLagTest {
    private val channel = EmbeddedChannel().apply { freezeTime() }
    private val observer = mockk<HttpServerObserver>(relaxed = true)
    private val runtime = ServerRuntime(null, observer = observer)

    @AfterEach
    fun tearDown() {
        runtime.stopLagSamplers()
        runtime.scope.cancel()
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when a loop stalls then one sample records the delay and shutdown stops sampling`() {
        every { observer.eventLoopLagInterval } returns 100.nanoseconds
        var now = 0L
        runtime.startLagSamplers(channel.eventLoop()) { now }
        now = 350L
        channel.advanceTimeBy(now, TimeUnit.NANOSECONDS)
        channel.runScheduledPendingTasks()
        verify(exactly = 1) { observer.eventLoopLag(0, 250L) }
        runtime.stopLagSamplers()
        channel.advanceTimeBy(500, TimeUnit.NANOSECONDS)
        channel.runScheduledPendingTasks()
        verify(exactly = 1) { observer.eventLoopLag(any(), any()) }
    }

    @Test
    fun `when lag sampling is off then the loop has no scheduled task`() {
        every { observer.eventLoopLagInterval } returns Duration.ZERO
        runtime.startLagSamplers(channel.eventLoop())
        assertEquals(-1L, channel.runScheduledPendingTasks())
    }
}
