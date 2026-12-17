package org.vaxcer.netty

import io.netty.buffer.Unpooled
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.DefaultHttpHeaders
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpMethod
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionData
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionUtil
import io.netty.handler.codec.http.websocketx.extensions.WebSocketServerExtension
import io.netty.handler.codec.http.websocketx.extensions.compression.PerMessageDeflateServerExtensionHandshaker
import io.netty.handler.timeout.IdleStateHandler
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.server.ServerConfig
import org.vaxcer.web.websocket.WebSocketHandler
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** Completes the WebSocket handshake and replaces the HTTP handlers with [WebSocketSessionHandler]. */
internal class WebSocketUpgrade(private val config: ServerConfig, private val runtime: ServerRuntime) {
    /**
     * Call with a valid upgrade request on the connection's event loop. Calls [onHandshake] when the handshake succeeds or fails.
     * Returns false without calling it if the client requests an unsupported WebSocket version. The connection then closes.
     */
    fun start(
        ctx: ChannelHandlerContext,
        request: HttpRequest,
        uri: String,
        response: HttpResponse,
        handler: WebSocketHandler,
        context: CoroutineContext,
        onHandshake: (Boolean) -> Unit,
    ): Boolean {
        val channel = ctx.channel()
        val handshakeRequest = DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri, Unpooled.EMPTY_BUFFER)
        request.headers.forEach { name, value -> handshakeRequest.headers().add(name, value) }
        val location = (if (request.scheme == "https") "wss://" else "ws://") + (request.headers["Host"] ?: "localhost") + uri
        val compression = if (config.webSocketCompression) negotiateCompression(request.headers["Sec-WebSocket-Extensions"]) else null
        val handshaker = WebSocketServerHandshakerFactory(location, null, compression != null, config.webSocketMaxFrameSize).newHandshaker(handshakeRequest)
        if (handshaker == null) {
            WebSocketServerHandshakerFactory.sendUnsupportedVersionResponse(channel).addListener(ChannelFutureListener.CLOSE)
            return false
        }

        val pipeline = channel.pipeline()
        for (name in REMOVED_HANDLERS) if (pipeline.get(name) != null) pipeline.remove(name)
        if (pipeline.get(NettyHttpServer.IDLE) != null && config.idleTimeout.isPositive()) {
            pipeline.replace(NettyHttpServer.IDLE, NettyHttpServer.IDLE, IdleStateHandler(config.idleTimeout.inWholeNanoseconds, 0, 0, TimeUnit.NANOSECONDS))
        }
        val session = WebSocketSessionHandler(request, runtime, handler, context)
        pipeline.addLast(AGGREGATOR, WebSocketFrameAggregator(config.webSocketMaxMessageSize))
        pipeline.addLast(SESSION, session)

        val headers = DefaultHttpHeaders()
        response.headers.forEach { name, value -> headers.add(name, value) }
        compression?.let { headers.set(HttpHeaderNames.SEC_WEBSOCKET_EXTENSIONS, formatExtension(it.newReponseData())) }
        handshaker.handshake(channel, handshakeRequest, headers, channel.newPromise()).addListener(ChannelFutureListener { future ->
            onHandshake(future.isSuccess)
            if (future.isSuccess) {
                // The handshaker installs the frame codec as "wsdecoder" and "wsencoder". Compression works on frames, so it goes after them.
                compression?.let { extension ->
                    pipeline.addAfter(DECODER, INFLATER, extension.newExtensionDecoder())
                    pipeline.addAfter(ENCODER, DEFLATER, extension.newExtensionEncoder())
                }
                session.start()
            } else {
                channel.close()
            }
        })
        return true
    }

    /**
     * Accepts the first permessage-deflate offer in [header], or returns null.
     * Limits decompressed messages to the WebSocket message size so a small compressed frame cannot expand without bound.
     */
    private fun negotiateCompression(header: String?): WebSocketServerExtension? {
        if (header.isNullOrBlank()) return null
        val handshaker = PerMessageDeflateServerExtensionHandshaker(6, false, PerMessageDeflateServerExtensionHandshaker.MAX_WINDOW_SIZE, false, false, config.webSocketMaxMessageSize)
        val offers = try {
            WebSocketExtensionUtil.extractExtensions(header)
        } catch (_: RuntimeException) {
            return null
        }
        return offers.firstNotNullOfOrNull { handshaker.handshakeExtension(it) }
    }

    private fun formatExtension(data: WebSocketExtensionData): String =
        data.name() + data.parameters().entries.joinToString("") { (name, value) -> if (value == null) "; $name" else "; $name=$value" }

    private companion object {
        private const val AGGREGATOR = "wsAggregator"
        private const val SESSION = "wsSession"
        private const val DECODER = "wsdecoder"
        private const val ENCODER = "wsencoder"
        private const val INFLATER = "wsInflater"
        private const val DEFLATER = "wsDeflater"
        /** HTTP/1.1 handlers that must not see WebSocket frames. The handshaker removes the codec and the aggregator itself. */
        private val REMOVED_HANDLERS = listOf(
            NettyHttpServer.KEEP_ALIVE, NettyHttpServer.STREAMING_BODY, NettyHttpServer.READ_TIMER_START,
            NettyHttpServer.READ_TIMER_END, NettyHttpServer.COMPRESSOR,
        )
    }
}
