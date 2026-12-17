package org.vaxcer.netty

import io.netty.buffer.ByteBuf
import io.netty.buffer.ByteBufUtil
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.http.RequestBodyStream
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.FlowCollector
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Passes request body chunks from Netty to the handler coroutine.
 *
 * The connection's event loop produces chunks. The handler coroutine collects them.
 * Pauses socket reads above [HIGH_WATER] and resumes them below [LOW_WATER].
 */
internal class NettyBodyStream(
    private val channel: io.netty.channel.Channel,
    override val contentLength: Long?,
    /** A negative value disables the size limit. */
    private val maxBytes: Long,
) : RequestBodyStream {
    private val chunks = Channel<ByteArray>(Channel.UNLIMITED)
    private val buffered = AtomicLong()
    private val collected = AtomicBoolean()
    private val gate = ReadGate.of(channel)
    private var received = 0L
    private var discarding = false
    /** Maximum cumulative bytes allowed while discarding. A negative value means no discard limit has been set. */
    private var swallowUntil = -1L

    /** Whether the full request body has arrived. */
    @Volatile
    var completed: Boolean = false
        private set

    init {
        if (maxBytes >= 0 && contentLength != null && contentLength > maxBytes) {
            discarding = true
            chunks.close(tooLarge())
        }
    }

    fun offer(content: ByteBuf) {
        val size = content.readableBytes()
        if (size == 0) return
        received += size
        if (discarding) {
            if (swallowUntil >= 0 && received > swallowUntil) channel.close() // Discard limit exceeded.
            return
        }
        if (maxBytes >= 0 && received > maxBytes) {
            discarding = true
            chunks.close(tooLarge())
            gate.resume(ReadGate.Reason.BODY)
            return
        }
        chunks.trySend(ByteBufUtil.getBytes(content))
        if (buffered.addAndGet(size.toLong()) > HIGH_WATER) gate.pause(ReadGate.Reason.BODY)
    }

    fun complete() {
        completed = true
        chunks.close()
        gate.resume(ReadGate.Reason.BODY)
    }

    fun fail(cause: Throwable) {
        chunks.close(cause)
        gate.resume(ReadGate.Reason.BODY)
    }

    /** Discards remaining chunks as they arrive when the handler returns before consuming the body. */
    fun discard() {
        discarding = true
        chunks.cancel()
        gate.resume(ReadGate.Reason.BODY)
    }

    /**
     * Returns true if the connection can stay open while the remaining body is discarded.
     * - With Content-Length, the remaining bytes must fit within [limit].
     * - With chunked encoding, close the connection if more than [limit] bytes arrive or draining exceeds [SWALLOW_TIMEOUT_SECONDS].
     */
    fun swallowRemaining(limit: Long = SWALLOW_LIMIT): Boolean {
        val length = contentLength
        if (length != null) {
            if (length - received > limit) return false
            discard()
            return true
        }
        // The remaining chunked length is unknown. Keep the connection open while draining within the byte and time limits.
        swallowUntil = received + limit
        discard()
        channel.eventLoop().schedule({ if (!completed) channel.close() }, SWALLOW_TIMEOUT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
        return true
    }

    override suspend fun collect(collector: FlowCollector<ByteArray>) {
        check(collected.compareAndSet(false, true)) { "The request body stream can be collected only once" }
        val loop = channel.eventLoop()
        for (chunk in chunks) {
            // ReadGate is confined to the event loop. A @Blocking handler collects on a worker.
            if (buffered.addAndGet(-chunk.size.toLong()) < LOW_WATER && (!loop.inEventLoop() || gate.isPaused(ReadGate.Reason.BODY))) {
                loop.execute { if (buffered.get() < LOW_WATER && gate.isPaused(ReadGate.Reason.BODY)) gate.resume(ReadGate.Reason.BODY) }
            }
            collector.emit(chunk)
        }
    }

    private fun tooLarge() = ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Request body exceeds ${maxBytes} bytes")

    override fun toString(): String = "RequestBodyStream(contentLength=$contentLength, received=$received)"

    companion object {
        const val HIGH_WATER: Long = 1L shl 20
        const val LOW_WATER: Long = 256L shl 10
        const val SWALLOW_LIMIT: Long = 2L shl 20
        const val SWALLOW_TIMEOUT_SECONDS: Long = 5
    }
}

/** A streaming request. Its headers reach the dispatcher before its body. */
internal class StreamingRequest(val request: io.netty.handler.codec.http.HttpRequest, val body: NettyBodyStream)
