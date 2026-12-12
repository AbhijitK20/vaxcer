package io.vaxcer.netty

import io.netty.buffer.ByteBufUtil
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelFuture
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.handler.codec.TooLongFrameException
import io.netty.handler.codec.http.DefaultFullHttpRequest
import io.netty.handler.codec.http.DefaultFullHttpResponse
import io.netty.handler.codec.http.DefaultHttpContent
import io.netty.handler.codec.http.DefaultHttpHeaders
import io.netty.handler.codec.http.FullHttpRequest
import io.netty.handler.codec.http.HttpHeaderNames
import io.netty.handler.codec.http.HttpHeaderValues
import io.netty.handler.codec.http.HttpMethod as NettyHttpMethod
import io.netty.handler.codec.http.HttpRequest as NettyRequest
import io.netty.handler.codec.http.HttpResponse as NettyHttpResponse
import io.netty.handler.codec.http.HttpResponseStatus
import io.netty.handler.codec.http.HttpUtil
import io.netty.handler.codec.http.HttpVersion
import io.netty.handler.codec.http.LastHttpContent
import io.netty.handler.codec.http.QueryStringDecoder
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator
import io.netty.handler.codec.http.websocketx.WebSocketServerHandshakerFactory
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionData
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionUtil
import io.netty.handler.codec.http.websocketx.extensions.WebSocketServerExtension
import io.netty.handler.codec.http.websocketx.extensions.compression.PerMessageDeflateServerExtensionHandshaker
import io.netty.handler.codec.http2.Http2StreamChannel
import io.netty.handler.ssl.SslHandler
import io.netty.handler.timeout.IdleStateEvent
import io.netty.handler.timeout.IdleStateHandler
import io.netty.util.ReferenceCountUtil
import io.vaxcer.web.HttpExchangeObservation
import io.vaxcer.web.HttpExchangeObserver
import io.vaxcer.web.WebHandler
import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.server.ServerConfig
import io.vaxcer.web.websocket.isWebSocketUpgrade
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Converts Netty messages to [HttpRequest] and runs [WebHandler] in a coroutine for each request on this connection.
 *
 * - The coroutine starts immediately on the connection's event loop with UNDISPATCHED.
 *     A handler that never suspends avoids a thread switch.
 * - Handles one request at a time and queues the rest to preserve HTTP/1.1 pipelined response order.
 *     Pauses reads when the queue reaches [MAX_PENDING]. Otherwise reads stay enabled so the handler can detect EOF.
 * - Cancels the active handler coroutine if the client disconnects.
 *
 * Only the connection's event-loop thread accesses this handler's state.
 */
internal class RequestDispatchHandler(
    private val webHandler: WebHandler,
    private val runtime: ServerRuntime,
    private val observer: HttpExchangeObserver?,
    private val config: ServerConfig,
) : ChannelInboundHandlerAdapter() {

    private var inFlight: Job? = null
    private var exchange: HttpExchangeObservation? = null
    private var busy = false
    /** A [FullHttpRequest] or [StreamingRequest]. */
    private val pending = ArrayDeque<Any>()
    private var remoteAddress: String? = null
    private var scheme = "http"
    /** Set by [DrainEvent]. Responses then close the connection instead of keeping it alive. */
    private var draining = false

    override fun handlerAdded(ctx: ChannelHandlerContext) {
        // An HTTP/2 stream channel belongs to the connection channel that holds the socket and TLS state.
        val connection = (ctx.channel() as? Http2StreamChannel)?.parent() ?: ctx.channel()
        remoteAddress = (connection.remoteAddress() as? InetSocketAddress)?.address?.hostAddress
        if (connection.pipeline().get(SslHandler::class.java) != null) scheme = "https"
    }

    /** Closes an idle connection unless a handler or response is still running. During a drain, closes busy connections after their response. */
    override fun userEventTriggered(ctx: ChannelHandlerContext, evt: Any) {
        if (evt === DrainEvent) draining = true
        if (evt is IdleStateEvent || evt === DrainEvent) {
            if (!busy && pending.isEmpty()) ctx.close()
            return
        }
        ctx.fireUserEventTriggered(evt)
    }

    override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
        if (msg !is FullHttpRequest && msg !is StreamingRequest) {
            ctx.fireChannelRead(msg)
            return
        }
        if (busy) {
            pending.addLast(msg)
            if (pending.size >= MAX_PENDING) ReadGate.of(ctx.channel()).pause(ReadGate.Reason.PIPELINE)
            return
        }
        busy = true
        handle(ctx, msg)
    }

    private fun handle(ctx: ChannelHandlerContext, msg: Any) {
        when (msg) {
            is FullHttpRequest -> try {
                process(ctx, msg)
            } finally {
                msg.release()
            }
            is StreamingRequest -> processStreaming(ctx, msg)
        }
    }

    /** Processes the next queued request on the event loop after the response has been written. */
    private fun onResponseWritten(ctx: ChannelHandlerContext) {
        busy = false
        val next = pending.removeFirstOrNull()
        if (next != null) {
            busy = true
            handle(ctx, next)
        }
        if (pending.size < MAX_PENDING) ReadGate.of(ctx.channel()).resume(ReadGate.Reason.PIPELINE)
    }

    private fun process(ctx: ChannelHandlerContext, msg: FullHttpRequest) {
        val keepAlive = HttpUtil.isKeepAlive(msg)
        if (!msg.decoderResult().isSuccess) {
            respond(ctx, HttpResponse.status(HttpStatus.BAD_REQUEST), msg.protocolVersion(), keepAlive = false, head = false, body = null)
            return
        }
        val method = HttpMethod.resolve(msg.method().name())
        if (method == null) {
            respond(ctx, HttpResponse.status(HttpStatus.NOT_IMPLEMENTED), msg.protocolVersion(), keepAlive, head = false, body = null)
            return
        }
        // Copy the required data before Netty releases the message on return.
        val request = toRequest(msg, method, ByteBufUtil.getBytes(msg.content()))
            ?: return rejectQuery(ctx, msg, method, body = null)
        dispatch(ctx, request, keepAlive, body = null, uri = msg.uri())
    }

    /** Starts the handler with the headers while chunks continue arriving through [StreamingRequest.body]. */
    private fun processStreaming(ctx: ChannelHandlerContext, msg: StreamingRequest) {
        val head = msg.request
        val method = HttpMethod.resolve(head.method().name())!!
        val request = toRequest(head, method, EMPTY, msg.body)
            ?: return rejectQuery(ctx, head, method, msg.body)
        dispatch(ctx, request, HttpUtil.isKeepAlive(head), body = msg.body, uri = head.uri())
    }

    /** Returns null if the query string has invalid percent encoding. */
    private fun toRequest(head: NettyRequest, method: HttpMethod, body: ByteArray, bodyStream: NettyBodyStream? = null): NettyHttpRequest? {
        val query = QueryStringDecoder(head.uri())
        val parameters = try {
            query.parameters()
        } catch (_: IllegalArgumentException) {
            return null
        }
        return NettyHttpRequest(
            protocolVersion = head.protocolVersion(),
            method = method,
            path = query.rawPath(),
            headers = copyHeaders(head),
            queryParameters = parameters,
            pathVariables = emptyMap(),
            body = body,
            bodyStream = bodyStream,
            remoteAddress = remoteAddress,
            scheme = scheme,
        )
    }

    private fun rejectQuery(ctx: ChannelHandlerContext, head: NettyRequest, method: HttpMethod, body: NettyBodyStream?) {
        val response = HttpResponse.text("Invalid percent encoding in the query string", HttpStatus.BAD_REQUEST)
        respond(ctx, response, head.protocolVersion(), HttpUtil.isKeepAlive(head), head = method == HttpMethod.HEAD, body)
    }

    private fun dispatch(ctx: ChannelHandlerContext, request: NettyHttpRequest, keepAlive: Boolean, body: NettyBodyStream?, uri: String) {
        val requestId = request.headers[REQUEST_ID_HEADER]?.takeIf { it.isValidRequestId() } ?: runtime.nextRequestId()
        val baseContext = runtime.requestContext(ctx.channel().eventLoop(), requestId)
        // Always present so that filters such as tracing can read the matched route.
        val observation = HttpExchangeObservation(request.method)
        exchange = observation
        val context = baseContext + observation

        // UNDISPATCHED runs up to the first suspension in this call. Monitor that segment for blocking as well.
        val job = monitored {
            runtime.scope.launch(context, start = CoroutineStart.UNDISPATCHED) {
                val response = try {
                    webHandler.handle(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // WebHandler converts exceptions to responses. A failure here came from error handling itself.
                    log.error("Failed to handle request {}", request, e)
                    HttpResponse.status(HttpStatus.INTERNAL_SERVER_ERROR)
                }
                observation.status = response.status.code
                if (REQUEST_ID_HEADER !in response.headers) response.headers[REQUEST_ID_HEADER] = requestId
                val stream = response.stream
                val webSocket = response.webSocket
                val head = request.method == HttpMethod.HEAD
                when {
                    webSocket != null -> upgrade(ctx, request, uri, response, webSocket, baseContext, keepAlive)
                    stream == null -> respond(ctx, response, request.protocolVersion, keepAlive, head, body)
                    else -> respondStreaming(ctx, response, stream, request.protocolVersion, keepAlive, head, body)
                }
            }
        }
        runtime.track(job)
        inFlight = job
        job.invokeOnCompletion { cause ->
            if (inFlight === job) inFlight = null
            if (cause != null) ctx.close()
        }
    }

    private inline fun <T> monitored(block: () -> T): T = runtime.monitor?.monitored(block) ?: block()

    /**
     * Completes the WebSocket handshake and replaces the HTTP handlers with [WebSocketSessionHandler].
     * HTTP/2 streams and requests that are not valid upgrades receive 400.
     */
    private fun upgrade(
        ctx: ChannelHandlerContext,
        request: NettyHttpRequest,
        uri: String,
        response: HttpResponse,
        handler: io.vaxcer.web.websocket.WebSocketHandler,
        context: kotlin.coroutines.CoroutineContext,
        keepAlive: Boolean,
    ) {
        val channel = ctx.channel()
        if (!channel.isActive) return
        if (channel is Http2StreamChannel || request.method != HttpMethod.GET || !isWebSocketUpgrade(request)) {
            exchange?.status = HttpStatus.BAD_REQUEST.code
            respond(ctx, HttpResponse.text("A WebSocket upgrade requires an HTTP/1.1 GET request with Upgrade: websocket", HttpStatus.BAD_REQUEST), request.protocolVersion, keepAlive, head = false, body = null)
            return
        }
        val handshakeRequest = DefaultFullHttpRequest(HttpVersion.HTTP_1_1, NettyHttpMethod.GET, uri, Unpooled.EMPTY_BUFFER)
        request.headers.forEach { name, value -> handshakeRequest.headers().add(name, value) }
        val location = (if (scheme == "https") "wss://" else "ws://") + (request.headers["Host"] ?: "localhost") + uri
        val compression = if (config.webSocketCompression) negotiateCompression(request.headers["Sec-WebSocket-Extensions"]) else null
        val handshaker = WebSocketServerHandshakerFactory(location, null, compression != null, config.webSocketMaxFrameSize).newHandshaker(handshakeRequest)
        if (handshaker == null) {
            WebSocketServerHandshakerFactory.sendUnsupportedVersionResponse(channel).addListener(ChannelFutureListener.CLOSE)
            reportExchange(false)
            return
        }

        val pipeline = channel.pipeline()
        for (name in UPGRADE_REMOVED_HANDLERS) if (pipeline.get(name) != null) pipeline.remove(name)
        if (pipeline.get(NettyHttpServer.IDLE) != null && config.idleTimeout.isPositive()) {
            pipeline.replace(NettyHttpServer.IDLE, NettyHttpServer.IDLE, IdleStateHandler(config.idleTimeout.inWholeNanoseconds, 0, 0, TimeUnit.NANOSECONDS))
        }
        val session = WebSocketSessionHandler(request, runtime, handler, context)
        pipeline.addLast(WS_AGGREGATOR, WebSocketFrameAggregator(config.webSocketMaxMessageSize))
        pipeline.addLast(WS_SESSION, session)

        val headers = DefaultHttpHeaders()
        response.headers.forEach { name, value -> headers.add(name, value) }
        compression?.let { headers.set(HttpHeaderNames.SEC_WEBSOCKET_EXTENSIONS, formatExtension(it.newReponseData())) }
        handshaker.handshake(channel, handshakeRequest, headers, channel.newPromise()).addListener(ChannelFutureListener { future ->
            exchange?.status = 101
            reportExchange(future.isSuccess)
            if (future.isSuccess) {
                // The handshaker installs the frame codec as "wsdecoder" and "wsencoder". Compression works on frames, so it goes after them.
                compression?.let { extension ->
                    pipeline.addAfter(WS_DECODER, WS_INFLATER, extension.newExtensionDecoder())
                    pipeline.addAfter(WS_ENCODER, WS_DEFLATER, extension.newExtensionEncoder())
                }
                session.start()
            } else {
                channel.close()
            }
        })
        while (pending.isNotEmpty()) ReferenceCountUtil.release(pending.removeFirst())
        pipeline.remove(this)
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

    /** Limits the length and characters of the request ID before including it in logs or response headers. */
    private fun String.isValidRequestId(): Boolean =
        length in 1..128 && all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' || it == ':' }

    /**
     * When responding before the request ends, drain up to 2 MB of the remaining body to keep the connection open.
     * Close immediately if the known remainder exceeds the limit. For a chunked body, close if draining exceeds the limit.
     */
    private fun keepAliveAfter(keepAlive: Boolean, body: NettyBodyStream?): Boolean {
        if (body == null || body.completed) return keepAlive
        if (body.swallowRemaining()) return keepAlive // Keep the connection open while draining the remaining body.
        body.discard()
        return false
    }

    private fun respond(ctx: ChannelHandlerContext, response: HttpResponse, version: HttpVersion, keepAlive: Boolean, head: Boolean, body: NettyBodyStream?) {
        val channel = ctx.channel()
        if (!channel.isActive) return
        val keep = keepAliveAfter(keepAlive, body) && !draining
        val nettyResponse = DefaultFullHttpResponse(
            HttpVersion.HTTP_1_1,
            HttpResponseStatus.valueOf(response.status.code, response.status.reason),
            if (head || response.body.isEmpty()) Unpooled.EMPTY_BUFFER else Unpooled.wrappedBuffer(response.body),
        )
        val headers = nettyResponse.headers()
        response.headers.forEach { name, value -> headers.add(name, value) }
        when (response.status.code) {
            // RFC 9110 8.6: no Content-Length on 204. On 304 only the length of the 200 body, so keep what the handler set.
            204 -> headers.remove(HttpHeaderNames.CONTENT_LENGTH)
            304 -> Unit
            else -> {
                // A HEAD handler can supply the GET length without constructing the body.
                val declared = if (head && response.body.isEmpty()) headers.get(HttpHeaderNames.CONTENT_LENGTH) else null
                val length = declared?.takeIf { it.isNotEmpty() && it.all { ch -> ch in '0'..'9' } }
                headers.set(HttpHeaderNames.CONTENT_LENGTH, length ?: response.body.size)
            }
        }
        setConnection(nettyResponse, version, keep)

        ctx.writeAndFlush(nettyResponse).addListener(written(ctx, keep))
    }

    private fun setConnection(response: NettyHttpResponse, requestVersion: HttpVersion, keep: Boolean) {
        if (requestVersion == HttpVersion.HTTP_1_0) {
            response.headers().remove(HttpHeaderNames.TRANSFER_ENCODING)
            response.headers().set(HttpHeaderNames.CONNECTION, if (keep) HttpHeaderValues.KEEP_ALIVE else HttpHeaderValues.CLOSE)
        } else {
            HttpUtil.setKeepAlive(response, keep)
        }
    }

    private fun reportExchange(completed: Boolean) {
        val current = exchange ?: return
        exchange = null
        try {
            observer?.finished(current.method, current.route, current.status, completed, System.nanoTime() - current.startedAt)
        } catch (e: Exception) {
            log.warn("HTTP observer callback failed", e)
        }
    }

    private fun written(ctx: ChannelHandlerContext, keep: Boolean) = ChannelFutureListener { future ->
        reportExchange(future.isSuccess)
        if (future.isSuccess) {
            if (keep) onResponseWritten(ctx) else ctx.close()
        } else {
            log.debug("Failed to write response", future.cause())
            future.channel().close()
        }
    }

    /**
     * Sends headers first, then writes each element of the response stream as it arrives.
     * Suspends collection while the socket is not writable.
     * After headers are sent, close the connection on failure so the client can detect an incomplete response.
     */
    private suspend fun respondStreaming(
        ctx: ChannelHandlerContext,
        response: HttpResponse,
        stream: Flow<ByteArray>,
        version: HttpVersion,
        keepAlive: Boolean,
        head: Boolean,
        body: NettyBodyStream?,
    ) {
        val channel = ctx.channel()
        if (!channel.isActive) return
        // The response stream can consume the request body, for example while processing an upload.
        // Check for unread request data after the response stream finishes.
        val start = StreamingHttpResponse(version, HttpResponseStatus.valueOf(response.status.code, response.status.reason))
        response.headers.forEach { name, value -> start.headers().add(name, value) }
        // HTTP/1.0 uses connection close to delimit a stream with no declared length.
        val declared = response.headers[HttpHeaderNames.CONTENT_LENGTH.toString()]?.toLongOrNull()?.takeIf { it >= 0 }
        val reuse = keepAlive && !draining && (declared != null || version != HttpVersion.HTTP_1_0)
        if (declared == null) {
            start.headers().remove(HttpHeaderNames.CONTENT_LENGTH)
            if (version != HttpVersion.HTTP_1_0) HttpUtil.setTransferEncodingChunked(start, true)
        }
        setConnection(start, version, reuse)
        if (head) {
            ctx.write(start)
            finish(ctx, reuse, body)
            return
        }
        ctx.writeAndFlush(start)
        var written = 0L
        try {
            stream.collect { bytes ->
                if (bytes.isEmpty()) return@collect
                written += bytes.size
                if (declared != null && written > declared) throw IOException("Response stream exceeds Content-Length $declared")
                val future = ctx.writeAndFlush(DefaultHttpContent(Unpooled.wrappedBuffer(bytes)))
                if (!channel.isWritable) future.awaitWritten()
            }
            if (declared != null && written != declared) throw IOException("Response stream ended after $written of $declared bytes")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log.warn("Closing connection after a streaming response failed", e)
            ctx.close()
            return
        }
        finish(ctx, reuse, body)
    }

    /** Flushes the end of the stream and checks whether the connection can be reused. */
    private fun finish(ctx: ChannelHandlerContext, keepAlive: Boolean, body: NettyBodyStream?) {
        val keep = keepAliveAfter(keepAlive, body)
        val future = ctx.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT)
        future.addListener(written(ctx, keep))
    }

    private suspend fun ChannelFuture.awaitWritten() {
        if (isDone) {
            if (!isSuccess) throw IOException("Failed to write response", cause())
            return
        }
        suspendCancellableCoroutine { continuation ->
            addListener(ChannelFutureListener { future ->
                if (future.isSuccess) continuation.resume(Unit) else continuation.resumeWithException(IOException("Failed to write response", future.cause()))
            })
        }
    }

    private fun copyHeaders(msg: NettyRequest): HttpHeaders {
        val headers = HttpHeaders()
        for ((name, value) in msg.headers().iteratorCharSequence()) {
            headers.add(name.toString(), value.toString())
        }
        return headers
    }

    override fun channelInactive(ctx: ChannelHandlerContext) {
        reportExchange(false)
        inFlight?.cancel(CancellationException("Client disconnected"))
        while (pending.isNotEmpty()) ReferenceCountUtil.release(pending.removeFirst())
        super.channelInactive(ctx)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
        when (cause) {
            is IOException -> log.debug("Connection I/O error: {}", cause.message)
            is TooLongFrameException -> log.debug("Request too large: {}", cause.message)
            else -> log.warn("Channel pipeline failed", cause)
        }
        ctx.close()
    }

    private companion object {
        private val log = LoggerFactory.getLogger(RequestDispatchHandler::class.java)
        private const val REQUEST_ID_HEADER = "X-Request-Id"
        private const val MAX_PENDING = 32
        private const val WS_AGGREGATOR = "wsAggregator"
        private const val WS_SESSION = "wsSession"
        private const val WS_DECODER = "wsdecoder"
        private const val WS_ENCODER = "wsencoder"
        private const val WS_INFLATER = "wsInflater"
        private const val WS_DEFLATER = "wsDeflater"
        /** HTTP/1.1 handlers that must not see WebSocket frames. The handshaker removes the codec and the aggregator itself. */
        private val UPGRADE_REMOVED_HANDLERS = listOf(
            NettyHttpServer.KEEP_ALIVE, NettyHttpServer.STREAMING_BODY, NettyHttpServer.READ_TIMER_START,
            NettyHttpServer.READ_TIMER_END, NettyHttpServer.COMPRESSOR,
        )
        private val EMPTY = ByteArray(0)
    }
}
