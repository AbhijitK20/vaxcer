package org.vaxcer.test

import org.opentest4j.AssertionFailedError
import java.io.ByteArrayOutputStream
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A WebSocket connection opened by [TestClient.webSocket]. Receive methods wait up to the client's timeout and fail the test
 * if no message arrives. Fragmented messages are delivered whole.
 */
public class TestWebSocket internal constructor(
    private val socket: WebSocket,
    private val listener: Listener,
    private val timeout: Duration,
) : AutoCloseable {
    public fun send(text: String) {
        socket.sendText(text, true).get(timeout.toMillis(), TimeUnit.MILLISECONDS)
    }

    public fun send(bytes: ByteArray) {
        socket.sendBinary(ByteBuffer.wrap(bytes), true).get(timeout.toMillis(), TimeUnit.MILLISECONDS)
    }

    /** Waits for the next message and fails if it is not a text message. */
    public fun receiveText(): String = when (val message = receive()) {
        is String -> message
        else -> throw AssertionFailedError("Expected a text WebSocket message, got ${describe(message)}")
    }

    /** Waits for the next message and fails if it is not a binary message. */
    public fun receiveBinary(): ByteArray = when (val message = receive()) {
        is ByteArray -> message
        else -> throw AssertionFailedError("Expected a binary WebSocket message, got ${describe(message)}")
    }

    /** Waits until the server closes the connection and returns the close status code. Fails if a message arrives first. */
    public fun awaitClose(): Int = when (val message = receive()) {
        is Closed -> message.code
        else -> throw AssertionFailedError("Expected the WebSocket to close, got ${describe(message)}")
    }

    /** Sends a normal close frame (1000) and waits for the server's close frame. */
    override fun close() {
        if (socket.isOutputClosed) return
        runCatching { socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(timeout.toMillis(), TimeUnit.MILLISECONDS) }
        runCatching { listener.closed.get(timeout.toMillis(), TimeUnit.MILLISECONDS) }
        socket.abort()
    }

    private fun receive(): Any =
        listener.messages.poll(timeout.toMillis(), TimeUnit.MILLISECONDS)
            ?: throw AssertionFailedError("No WebSocket message within $timeout", TimeoutException())

    private fun describe(message: Any): String = when (message) {
        is String -> "text \"${message.take(200)}\""
        is ByteArray -> "${message.size} binary bytes"
        is Closed -> "close ${message.code} ${message.reason}"
        is Throwable -> "error ${message.message}"
        else -> message.toString()
    }

    internal class Closed(val code: Int, val reason: String)

    /** Joins fragments into whole messages and queues them: String, ByteArray, [Closed], or a Throwable. */
    internal class Listener : WebSocket.Listener {
        val messages = LinkedBlockingQueue<Any>()
        val closed = CompletableFuture<Unit>()
        private val text = StringBuilder()
        private val binary = ByteArrayOutputStream()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            text.append(data)
            if (last) messages.add(text.toString()).also { text.setLength(0) }
            webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            val chunk = ByteArray(data.remaining()).also(data::get)
            binary.writeBytes(chunk)
            if (last) messages.add(binary.toByteArray()).also { binary.reset() }
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            messages.add(Closed(statusCode, reason))
            closed.complete(Unit)
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            messages.add(error)
            closed.complete(Unit)
        }
    }
}
