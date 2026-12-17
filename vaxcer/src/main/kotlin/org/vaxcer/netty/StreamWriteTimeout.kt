package org.vaxcer.netty

import io.netty.channel.ChannelFuture
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelProgressiveFuture
import io.netty.channel.ChannelProgressiveFutureListener
import io.netty.handler.codec.http2.Http2StreamChannel
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * One timer per response, confined to the stream's event loop. A producer waiting for its next
 * element (for example an SSE source) has no write deadline unless a previous write is pending.
 */
internal class StreamWriteTimeout(
    private val ctx: ChannelHandlerContext,
    private val timeoutNanos: Long,
    private val nanoTime: () -> Long = System::nanoTime,
    private val onTimeout: () -> Unit,
) : ChannelProgressiveFutureListener {
    private var pending = 0
    private var lastProgress = 0L
    private var partialBytes = 0L
    private var timer: ScheduledFuture<*>? = null

    fun write(message: Any): ChannelFuture {
        val promise = ctx.newProgressivePromise()
        ctx.writeAndFlush(message, promise)
        if (!promise.isDone) {
            if (pending++ == 0) {
                progressed()
                if (timer == null) schedule(timeoutNanos)
            }
            promise.addListener(this)
        } else if (!promise.isSuccess) {
            ctx.close()
        }
        return promise
    }

    override fun operationProgressed(future: ChannelProgressiveFuture, progress: Long, total: Long) {
        if (progress > 0) progressed()
    }

    override fun operationComplete(future: ChannelProgressiveFuture) {
        pending--
        if (!future.isSuccess) ctx.close()
        else if (pending > 0) progressed()
    }

    private fun progressed() {
        lastProgress = nanoTime()
        partialBytes = currentProgress()
    }

    // HTTP/1 chunk encoding can combine several promises, hiding partial writes. Inspect the socket
    // buffer on its owning event loop. HTTP/2 siblings share a socket and must not reset this timer.
    private fun currentProgress(): Long {
        val channel = ctx.channel()
        if (channel is Http2StreamChannel) return 0L
        return channel.unsafe().outboundBuffer()?.currentProgress() ?: 0L
    }

    private fun schedule(delay: Long) {
        timer = ctx.executor().schedule({
            timer = null
            if (pending > 0 && ctx.channel().isActive) {
                if (currentProgress() != partialBytes) progressed()
                val remaining = timeoutNanos - (nanoTime() - lastProgress)
                if (remaining > 0) schedule(remaining) else onTimeout()
            }
        }, delay, TimeUnit.NANOSECONDS)
    }

    fun cancel() {
        timer?.cancel(false)
        timer = null
    }
}
