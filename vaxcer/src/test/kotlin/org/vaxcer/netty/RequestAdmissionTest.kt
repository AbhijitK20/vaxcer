package org.vaxcer.netty

import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelOutboundHandlerAdapter
import io.netty.channel.ChannelPromise
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.FullHttpResponse
import io.netty.handler.codec.http.HttpContent
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.LastHttpContent
import org.vaxcer.web.HttpServerObserver
import org.vaxcer.web.WebHandler
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.server.ServerConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.nanoseconds

class RequestAdmissionTest {
    private val observer = mockk<HttpServerObserver>(relaxed = true)
    private val runtime = ServerRuntime(null, 1, observer)
    private val web = mockk<WebHandler>()
    private val config = ServerConfig(maxConcurrentRequests = 1)
    private fun handler(settings: ServerConfig = config) = RequestDispatchHandler(web, runtime, observer, settings)
    private val first = EmbeddedChannel(handler())
    private val second = EmbeddedChannel(handler())

    private fun EmbeddedChannel.request() {
        writeInbound(DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/"))
    }

    private fun EmbeddedChannel.status(): Int {
        val response = readOutbound<FullHttpResponse>()
        return try {
            response.status().code()
        } finally {
            response.release()
        }
    }

    @AfterEach
    fun tearDown() {
        runtime.scope.cancel()
        first.finishAndReleaseAll()
        second.finishAndReleaseAll()
    }

    @Test
    fun `when the final stream write is pending then another channel cannot run its handler`() {
        lateinit var lastWrite: ChannelPromise
        first.pipeline().addFirst(object : ChannelOutboundHandlerAdapter() {
            override fun write(ctx: ChannelHandlerContext, msg: Any, promise: ChannelPromise) {
                if (msg is LastHttpContent) {
                    msg.release()
                    lastWrite = promise
                } else ctx.write(msg, promise)
            }
        })
        var calls = 0
        coEvery { web.handle(any()) } coAnswers {
            assertEquals(1, runtime.active)
            if (++calls == 1) HttpResponse.stream(flowOf(byteArrayOf(1))) else HttpResponse.ok("done")
        }
        first.request()
        second.request()
        assertEquals(503, second.status())
        assertEquals(1, calls)
        assertEquals(1, runtime.active)
        verify(exactly = 1) { observer.requestRejected() }

        lastWrite.setSuccess()
        assertEquals(0, runtime.active)
        second.request()
        assertEquals(200, second.status())
        assertEquals(0, runtime.active)
        verify(exactly = 2) { observer.activeRequests(1) }
        verify(exactly = 2) { observer.activeRequests(-1) }
    }

    @Test
    fun `when a pipelined request arrives at capacity then its body is released and the 503 stays in order`() {
        val result = CompletableDeferred<HttpResponse>()
        coEvery { web.handle(any()) } coAnswers { result.await() }
        first.request()
        val excess = DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/")
        excess.content().writeByte(1)
        first.writeInbound(excess)
        assertEquals(0, excess.refCnt())
        verify(exactly = 1) { observer.requestRejected() }
        assertTrue(first.outboundMessages().isEmpty())
        result.complete(HttpResponse.ok("done"))
        first.runPendingTasks()
        assertEquals(200, first.status())
        assertEquals(503, first.status())
        assertEquals(0, runtime.active)
    }

    @Test
    fun `when the header write fails then an idle producer releases its slot`() {
        checkFailedWrite(emitChunk = false)
    }

    @Test
    fun `when a chunk write fails on a writable channel then the producer releases its slot`() {
        checkFailedWrite(emitChunk = true)
    }

    private fun checkFailedWrite(emitChunk: Boolean) {
        lateinit var pending: ChannelPromise
        first.pipeline().addFirst(object : ChannelOutboundHandlerAdapter() {
            override fun write(ctx: ChannelHandlerContext, msg: Any, promise: ChannelPromise) {
                if (emitChunk && msg !is HttpContent) {
                    ctx.write(msg, promise)
                    return
                }
                if (msg is HttpContent) msg.release()
                pending = promise
            }
        })
        var cancelled = false
        coEvery { web.handle(any()) } returns HttpResponse.stream(flow {
            try {
                if (emitChunk) emit(byteArrayOf(1))
                awaitCancellation()
            } finally {
                cancelled = true
            }
        })
        first.request()
        assertTrue(first.isWritable)
        assertEquals(1, runtime.active)

        pending.setFailure(IOException("Stream stopped"))
        first.runPendingTasks()

        assertFalse(first.isActive)
        assertTrue(cancelled)
        assertEquals(0, runtime.active)
        verify(exactly = 1) { observer.activeRequests(-1) }
        coEvery { web.handle(any()) } returns HttpResponse.ok("done")
        second.request()
        assertEquals(200, second.status())
    }

    @Test
    fun `when a pending write expires then the producer is cancelled and releases its slot once`() {
        var cancelled = false
        coEvery { web.handle(any()) } returns HttpResponse.stream(flow {
            try {
                emit(byteArrayOf(1))
                awaitCancellation()
            } finally {
                cancelled = true
            }
        })
        lateinit var stalled: ChannelPromise
        val hold = object : ChannelOutboundHandlerAdapter() {
            override fun write(ctx: ChannelHandlerContext, msg: Any, promise: ChannelPromise) {
                if (msg is HttpContent) {
                    msg.release()
                    stalled = promise
                } else ctx.write(msg, promise)
            }
        }
        val channel = EmbeddedChannel(hold, handler(ServerConfig(responseWriteTimeout = 1.nanoseconds)))
        try {
            channel.freezeTime()
            channel.request()
            channel.advanceTimeBy(1, TimeUnit.SECONDS)
            channel.runPendingTasks()
            stalled.trySuccess()
            channel.runPendingTasks()
            assertFalse(channel.isActive)
            assertTrue(cancelled)
            assertEquals(0, runtime.active)
            verify(exactly = 1) { observer.responseWriteTimedOut() }
            verify(exactly = 1) { observer.activeRequests(-1) }
        } finally {
            channel.finishAndReleaseAll()
        }
    }

    @Test
    fun `when a client disconnects during suspension then cancellation releases the slot once`() {
        var cancelled = false
        coEvery { web.handle(any()) } coAnswers {
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        first.request()
        assertEquals(1, runtime.active)
        first.close()
        first.runPendingTasks()
        assertTrue(cancelled)
        assertEquals(0, runtime.active)
        verify(exactly = 1) { observer.activeRequests(-1) }
    }
}
