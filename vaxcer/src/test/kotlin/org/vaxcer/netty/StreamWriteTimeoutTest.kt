package org.vaxcer.netty

import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.channel.ChannelOutboundHandlerAdapter
import io.netty.channel.ChannelProgressivePromise
import io.netty.channel.ChannelPromise
import io.netty.channel.embedded.EmbeddedChannel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

class StreamWriteTimeoutTest {
    private var now = 0L
    private var timeouts = 0
    private val pending = mutableListOf<ChannelProgressivePromise>()
    private val channel = EmbeddedChannel(object : ChannelOutboundHandlerAdapter() {
        override fun write(ctx: ChannelHandlerContext, msg: Any, promise: ChannelPromise) {
            pending += promise as ChannelProgressivePromise
        }
    }, ChannelInboundHandlerAdapter()).apply { freezeTime() }
    private val timeout = StreamWriteTimeout(channel.pipeline().lastContext(), 100, { now }) { timeouts++ }

    private fun advance(nanos: Long) {
        now += nanos
        channel.advanceTimeBy(nanos, TimeUnit.NANOSECONDS)
        channel.runScheduledPendingTasks()
    }

    @AfterEach
    fun tearDown() {
        timeout.cancel()
        pending.forEach { it.trySuccess() }
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when progress stops then the timeout starts at the last byte written`() {
        timeout.write("body")
        advance(60)
        pending.single().setProgress(1, 2)
        advance(99)
        assertEquals(0, timeouts)
        advance(1)
        assertEquals(1, timeouts)
    }

    @Test
    fun `when more data is queued without progress then the deadline does not move`() {
        timeout.write("headers")
        advance(70)
        timeout.write("body")
        advance(30)
        assertEquals(1, timeouts)
    }

    @Test
    fun `when no write is pending then an idle producer has no deadline`() {
        timeout.write("headers")
        pending.first().setSuccess()
        advance(500)
        assertEquals(0, timeouts)
        timeout.write("event")
        advance(99)
        assertEquals(0, timeouts)
        timeout.cancel()
        advance(100)
        assertEquals(0, timeouts)
    }
}
