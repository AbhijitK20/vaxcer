package org.vaxcer.netty

import io.mockk.every
import io.mockk.mockk
import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.DefaultHttpContent
import io.netty.handler.codec.http.DefaultHttpRequest
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http2.Http2FrameCodecBuilder
import io.netty.handler.timeout.IdleStateEvent
import org.vaxcer.web.WebHandler
import org.vaxcer.web.error.ResponseStatusException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionTimeoutsTest {
    private fun timedChannel(): EmbeddedChannel {
        val timer = RequestReadTimer(TimeUnit.SECONDS.toNanos(1))
        // Freeze the clock so that real time spent in the test does not count toward the timeout.
        return EmbeddedChannel(timer.start, timer.end).also { it.freezeTime() }
    }

    @Test
    fun `when the read deadline expires before a request arrives then the connection closes`() {
        val channel = timedChannel()
        channel.writeInbound(Unpooled.copiedBuffer("GET / HTTP/1.1\r\n", Charsets.US_ASCII))
        channel.advanceTimeBy(999, TimeUnit.MILLISECONDS)
        channel.runScheduledPendingTasks()
        assertTrue(channel.isActive)
        channel.advanceTimeBy(1, TimeUnit.MILLISECONDS)
        channel.runScheduledPendingTasks()
        assertFalse(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when a request completes then the next bytes start a fresh deadline`() {
        val channel = timedChannel()
        channel.writeInbound(Unpooled.copiedBuffer("GET", Charsets.US_ASCII))
        channel.writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/"))
        channel.advanceTimeBy(5, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertTrue(channel.isActive)

        channel.writeInbound(Unpooled.copiedBuffer("GET", Charsets.US_ASCII))
        channel.advanceTimeBy(1, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertFalse(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when a stream receives body bytes then only the next request has a read deadline`() {
        val timer = RequestReadTimer(TimeUnit.SECONDS.toNanos(1))
        val channel = EmbeddedChannel(timer.start, timer.end).also { it.freezeTime() }
        channel.writeInbound(Unpooled.wrappedBuffer(byteArrayOf(1)))
        val request = DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/upload")
        channel.writeInbound(StreamingRequest(request, NettyBodyStream(channel, null, -1)))
        channel.writeInbound(Unpooled.wrappedBuffer(byteArrayOf(2)))
        channel.advanceTimeBy(2, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertTrue(channel.isActive)

        timer.streamingBodyComplete()
        channel.advanceTimeBy(2, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertTrue(channel.isActive)

        channel.writeInbound(Unpooled.wrappedBuffer(byteArrayOf(3)))
        channel.advanceTimeBy(1, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertFalse(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when a buffered request follows a complete one in the same read then its body has a fresh deadline`() {
        val channel = timedChannel()
        channel.writeInbound(Unpooled.wrappedBuffer(byteArrayOf(1)))
        channel.writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/"))
        channel.writeInbound(DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/orders"))
        channel.advanceTimeBy(1, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertFalse(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when an empty buffer arrives then the read deadline stays disarmed`() {
        val channel = timedChannel()
        channel.writeInbound(Unpooled.EMPTY_BUFFER)
        channel.advanceTimeBy(5, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertTrue(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when HTTP2 is idle then only connections without active streams close`() {
        val codec = Http2FrameCodecBuilder.forServer().build()
        val channel = EmbeddedChannel(codec, Http2ConnectionCloser(codec))
        codec.connection().remote().createStream(3, false)
        channel.pipeline().fireUserEventTriggered(IdleStateEvent.ALL_IDLE_STATE_EVENT)
        assertTrue(channel.isActive)

        codec.connection().stream(3).close()
        channel.pipeline().fireUserEventTriggered(IdleStateEvent.ALL_IDLE_STATE_EVENT)
        assertFalse(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `when an HTTP2 connection drains then the closer closes it through the codec`() {
        val codec = Http2FrameCodecBuilder.forServer().build()
        val channel = EmbeddedChannel(codec, Http2ConnectionCloser(codec))
        channel.pipeline().fireUserEventTriggered(DrainEvent)
        assertFalse(channel.isActive)
        channel.finishAndReleaseAll()
    }

    @Test
    fun `an HTTP2 connection drains until the active response finishes`() {
        val codec = Http2FrameCodecBuilder.forServer().build()
        val channel = EmbeddedChannel(codec, Http2ConnectionCloser(codec))
        try {
            channel.freezeTime()
            val stream = codec.connection().remote().createStream(3, true)
            channel.pipeline().fireUserEventTriggered(DrainEvent)
            channel.advanceTimeBy(1, TimeUnit.SECONDS)
            channel.runScheduledPendingTasks()
            assertTrue(codec.connection().goAwaySent())
            assertTrue(channel.isActive)

            codec.closeStreamLocal(stream, channel.newSucceededFuture())
            channel.runPendingTasks()
            assertFalse(channel.isActive)
        } finally {
            channel.finishAndReleaseAll()
        }
    }

    @Test
    fun `when a streaming body stalls then the reader receives 408 and the connection closes`() {
        val web = mockk<WebHandler> {
            every { acceptsStreamingBody(org.vaxcer.web.http.HttpMethod.POST, "/upload") } returns true
        }
        val handler = StreamingBodyHandler(web, -1, TimeUnit.SECONDS.toNanos(5))
        val channel = EmbeddedChannel(handler)
        channel.freezeTime()
        channel.writeInbound(DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/upload").apply { headers().set("Content-Length", 10) })
        val request = channel.readInbound<StreamingRequest>()

        channel.writeInbound(DefaultHttpContent(Unpooled.wrappedBuffer(byteArrayOf(1, 2))))
        channel.advanceTimeBy(5, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertTrue(channel.isActive, "data arrived in the first period")

        channel.advanceTimeBy(5, TimeUnit.SECONDS)
        channel.runScheduledPendingTasks()
        assertFalse(channel.isActive)
        val error = assertFailsWith<ResponseStatusException> { runBlocking { request.body.collect { } } }
        assertEquals(408, error.status.code)
        channel.finishAndReleaseAll()
    }
}
