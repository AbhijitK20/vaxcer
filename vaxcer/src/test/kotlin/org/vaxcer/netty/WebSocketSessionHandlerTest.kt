package org.vaxcer.netty

import io.mockk.mockk
import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.TooLongFrameException
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame
import io.netty.handler.timeout.IdleStateEvent
import org.vaxcer.runtime.BlockingWorkerRejectedException
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.websocket.WebSocketHandler
import org.vaxcer.web.websocket.WebSocketMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WebSocketSessionHandlerTest {
    private val runtime = ServerRuntime(null)
    private val channel = EmbeddedChannel()

    private val request = object : HttpRequest {
        override val method = HttpMethod.GET
        override val path = "/ws"
        override val headers = HttpHeaders()
        override val queryParameters = emptyMap<String, List<String>>()
        override val pathVariables = emptyMap<String, String>()
        override val body = ByteArray(0)
    }

    @AfterEach
    fun tearDown() {
        runtime.scope.cancel()
        channel.finishAndReleaseAll()
    }

    private fun start(handler: WebSocketHandler) {
        val session = WebSocketSessionHandler(request, runtime, handler, channel.eventLoop().asCoroutineDispatcher())
        channel.pipeline().addLast(session)
        session.start()
        channel.runPendingTasks()
    }

    private fun inbound(frame: Any) {
        channel.writeInbound(frame)
        channel.runPendingTasks()
    }

    private fun closeCode(): Int = channel.readOutbound<CloseWebSocketFrame>().let { frame -> frame.statusCode().also { frame.release() } }

    @Test
    fun `when a text frame arrives then the handler can send a reply`() {
        start { session -> for (message in session.incoming) session.send("echo:" + (message as WebSocketMessage.Text).text) }
        inbound(TextWebSocketFrame("hi"))
        val reply = channel.readOutbound<TextWebSocketFrame>()
        assertEquals("echo:hi", reply.text())
        reply.release()
    }

    @Test
    fun `when the peer sends control frames then the session answers ping and echoes close`() {
        start { awaitCancellation() }
        inbound(PingWebSocketFrame(Unpooled.wrappedBuffer(byteArrayOf(7))))
        val pong = channel.readOutbound<PongWebSocketFrame>()
        assertEquals(7, pong.content().getByte(0).toInt())
        pong.release()

        inbound(CloseWebSocketFrame(4000, "bye"))
        assertEquals(4000, closeCode())
        assertFalse(channel.isActive)
    }

    @Test
    fun `when the handler completes normally then the session closes with code 1000`() {
        start { }
        assertEquals(1000, closeCode())
    }

    @Test
    fun `when the worker rejects the handler then the session closes with code 1013`() {
        val rejection = mockk<BlockingWorkerRejectedException>(relaxed = true)
        start { throw rejection }
        assertEquals(1013, closeCode())
    }

    @Test
    fun `when the handler throws then the session closes with code 1011`() {
        start { error("boom") }
        assertEquals(1011, closeCode())
    }

    @Test
    fun `when a close reason exceeds the frame limit then its UTF-8 text is truncated`() {
        start { it.close(4001, "é".repeat(100)) }
        val frame = channel.readOutbound<CloseWebSocketFrame>()
        try {
            assertEquals(4001, frame.statusCode())
            val reason = frame.reasonText()
            assertTrue(reason.isNotEmpty())
            assertTrue("é".repeat(100).startsWith(reason))
            assertTrue(reason.toByteArray().size <= 123)
        } finally {
            frame.release()
        }
    }

    @Test
    fun `when a frame exceeds the limit then the session closes with code 1009`() {
        start { awaitCancellation() }
        channel.pipeline().fireExceptionCaught(TooLongFrameException("too long"))
        assertEquals(1009, closeCode())
    }

    @Test
    fun `when the client stays idle after a ping then the connection closes`() {
        start { awaitCancellation() }
        channel.pipeline().fireUserEventTriggered(IdleStateEvent.FIRST_READER_IDLE_STATE_EVENT)
        assertIs<PingWebSocketFrame>(channel.readOutbound<Any>()).release()
        assertTrue(channel.isActive)
        channel.pipeline().fireUserEventTriggered(IdleStateEvent.READER_IDLE_STATE_EVENT)
        assertFalse(channel.isActive)
    }

    @Test
    fun `when incoming messages accumulate then reads pause until the handler catches up`() {
        val release = CompletableDeferred<Unit>()
        val received = mutableListOf<String>()
        start { session ->
            release.await()
            for (message in session.incoming) received += (message as WebSocketMessage.Text).text
        }
        repeat(20) { inbound(TextWebSocketFrame("m$it")) }
        assertFalse(channel.config().isAutoRead)

        release.complete(Unit)
        channel.runPendingTasks()
        assertTrue(channel.config().isAutoRead)
        assertEquals((0 until 20).map { "m$it" }, received)
    }

    @Test
    fun `when the peer closes then the handler finishes the messages it already received`() {
        val release = CompletableDeferred<Unit>()
        val received = mutableListOf<String>()
        start { session ->
            for (message in session.incoming) {
                release.await()
                received += (message as WebSocketMessage.Text).text
            }
        }
        repeat(20) { inbound(TextWebSocketFrame("m$it")) }
        inbound(CloseWebSocketFrame(4000, "bye"))
        assertTrue(channel.isActive)

        release.complete(Unit)
        channel.runPendingTasks()
        assertEquals((0 until 20).map { "m$it" }, received)
        assertEquals(4000, closeCode())
        assertFalse(channel.isActive)
    }

    @Test
    fun `when the peer disconnects after its close frame then the handler still finishes`() {
        val release = CompletableDeferred<Unit>()
        val received = mutableListOf<String>()
        start { session ->
            for (message in session.incoming) {
                release.await()
                received += (message as WebSocketMessage.Text).text
            }
        }
        repeat(20) { inbound(TextWebSocketFrame("m$it")) }
        inbound(CloseWebSocketFrame(1000, ""))
        channel.close()
        release.complete(Unit)
        channel.runPendingTasks()
        assertEquals((0 until 20).map { "m$it" }, received)
    }

    @Test
    fun `when the handler does not finish after the peer closes then it is cancelled after the grace period`() {
        channel.freezeTime()
        var job: Job? = null
        start { session ->
            job = currentCoroutineContext()[Job]
            session.incoming.receive()
            awaitCancellation()
        }
        inbound(TextWebSocketFrame("hi"))
        inbound(CloseWebSocketFrame(4000, "bye"))
        channel.advanceTimeBy(4, TimeUnit.SECONDS)
        channel.runPendingTasks()
        assertTrue(job!!.isActive)

        channel.advanceTimeBy(1, TimeUnit.SECONDS)
        repeat(2) { channel.runPendingTasks() } // The timer fires first. It then queues the coroutine.
        assertEquals(4000, closeCode())
        assertTrue(job!!.isCancelled)
    }

    @Test
    fun `when the connection is lost without a close frame then the handler is cancelled at once`() {
        var job: Job? = null
        start { session ->
            job = currentCoroutineContext()[Job]
            session.incoming.receive()
            awaitCancellation()
        }
        inbound(TextWebSocketFrame("hi"))
        channel.close()
        channel.runPendingTasks()
        assertTrue(job!!.isCancelled)
    }
}
