package org.vaxcer.grpc

import io.netty.bootstrap.Bootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelFuture
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.EventLoopGroup
import io.netty.channel.local.LocalAddress
import io.netty.channel.local.LocalChannel
import io.netty.handler.codec.http2.Http2DataFrame
import io.netty.handler.codec.http2.Http2FrameCodecBuilder
import io.netty.handler.codec.http2.Http2HeadersFrame
import io.netty.handler.codec.http2.Http2MultiplexHandler
import io.netty.handler.codec.http2.Http2ResetFrame
import io.netty.handler.codec.http2.Http2StreamChannel
import io.netty.handler.codec.http2.Http2StreamChannelBootstrap
import io.netty.handler.codec.http2.Http2StreamFrame
import io.netty.util.AttributeKey
import io.netty.util.ReferenceCountUtil

/**
 * Relay a single HTTP/2 stream over an in-JVM Netty connection. gRPC owns message framing,
 * compression, metadata and trailers. No loopback socket or second public listener is needed.
 */
internal class SharedGrpcStream(
    private val address: LocalAddress,
    private val group: EventLoopGroup,
) : FrameRelay() {
    override fun handlerAdded(ctx: ChannelHandlerContext) {
        val incoming = ctx.channel() as Http2StreamChannel
        incoming.config().isAutoRead = false
        val connection = localConnection(incoming.parent())
        connection.addListener { connected ->
            if (!connected.isSuccess) {
                incoming.close()
                return@addListener
            }
            val opening = Http2StreamChannelBootstrap(connection.channel())
                .option(ChannelOption.AUTO_READ, false)
                .handler(FrameRelay(incoming))
                .open()
            opening.addListener {
                if (!it.isSuccess) {
                    incoming.close()
                } else {
                    val outgoing = opening.getNow()
                    incoming.eventLoop().execute {
                        if (incoming.isActive) {
                            incoming.closeFuture().addListener { outgoing.close() }
                            attach(ctx, outgoing)
                            outgoing.read()
                        } else outgoing.close()
                    }
                }
            }
        }
    }

    /** Streams of one HTTP connection share an event loop and one local HTTP/2 connection. */
    private fun localConnection(parent: Channel): ChannelFuture {
        val attribute = parent.attr(CONNECTION)
        attribute.get()?.let { if (it.channel().isOpen) return it }
        val connection = Bootstrap().group(group).channel(LocalChannel::class.java)
            .handler(object : ChannelInitializer<LocalChannel>() {
                override fun initChannel(ch: LocalChannel) {
                    ch.pipeline().addLast(Http2FrameCodecBuilder.forClient().build())
                    ch.pipeline().addLast(Http2MultiplexHandler(object : ChannelInitializer<Channel>() {
                        override fun initChannel(ch: Channel) { ch.close() }
                    }))
                }
            }).connect(address)
        attribute.set(connection)
        parent.closeFuture().addListener { connection.channel().close() }
        return connection
    }

    private companion object {
        val CONNECTION: AttributeKey<ChannelFuture> = AttributeKey.valueOf(SharedGrpcStream::class.java, "connection")
    }
}

/** Only the first read batch can arrive before the local connection is ready. */
internal open class FrameRelay(private var peer: Http2StreamChannel? = null) : ChannelInboundHandlerAdapter() {
    private val pending = ArrayDeque<Http2StreamFrame>()
    private var writing = 0
    private var endSent = false

    fun attach(ctx: ChannelHandlerContext, target: Http2StreamChannel) {
        peer = target
        while (pending.isNotEmpty()) forward(ctx, target, pending.removeFirst())
    }

    override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
        if (msg !is Http2HeadersFrame && msg !is Http2DataFrame) {
            ReferenceCountUtil.release(msg)
            return
        }
        val target = peer
        if (target == null) pending.addLast(msg)
        else forward(ctx, target, msg)
    }

    private fun forward(ctx: ChannelHandlerContext, target: Http2StreamChannel, frame: Http2StreamFrame) {
        endSent = (frame is Http2HeadersFrame && frame.isEndStream) || (frame is Http2DataFrame && frame.isEndStream)
        writing++
        target.writeAndFlush(frame.stream(target.stream())).addListener { result ->
            // Both channels have flow control. Resume the source only after the destination accepted the batch.
            ctx.executor().execute {
                writing--
                if (!result.isSuccess) ctx.close()
                // A read also returns HTTP/2 window credit for the final DATA frame.
                else if (writing == 0 && ctx.channel().isActive) ctx.read()
            }
        }
    }

    override fun userEventTriggered(ctx: ChannelHandlerContext, evt: Any) {
        if (evt is Http2ResetFrame) ctx.close() else ctx.fireUserEventTriggered(evt)
    }

    override fun channelInactive(ctx: ChannelHandlerContext) {
        while (pending.isNotEmpty()) ReferenceCountUtil.release(pending.removeFirst())
        if (!endSent) peer?.close()
        ctx.fireChannelInactive()
    }

    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
        ctx.close()
    }
}
