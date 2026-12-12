package io.vaxcer.web.http

import io.vaxcer.web.websocket.WebSocketHandler
import kotlinx.coroutines.flow.Flow

/**
 * An HTTP response. When [stream] is set, it takes precedence over [body].
 * The transport collects the stream while writing the response and cancels it if the client disconnects.
 *
 * When [webSocket] is set, the transport accepts the WebSocket upgrade and runs the handler. Create it with [webSocket].
 */
public class HttpResponse(
    public val status: HttpStatus = HttpStatus.OK,
    public val headers: HttpHeaders = HttpHeaders(),
    public val body: ByteArray = EMPTY,
    public val stream: Flow<ByteArray>? = null,
    public val webSocket: WebSocketHandler? = null,
) {
    /** Adds a `Set-Cookie` header and returns this response. */
    public fun withCookie(cookie: Cookie): HttpResponse = apply { headers.add(HttpHeader.SET_COOKIE, cookie.toSetCookieHeader()) }

    override fun toString(): String = when {
        webSocket != null -> "HttpResponse(WebSocket upgrade)"
        stream != null -> "HttpResponse($status, streaming)"
        else -> "HttpResponse($status, ${body.size} bytes)"
    }

    public companion object {
        private val EMPTY = ByteArray(0)
        private const val TEXT_PLAIN = "text/plain; charset=UTF-8"

        public fun text(text: String, status: HttpStatus = HttpStatus.OK): HttpResponse =
            HttpResponse(
                status = status,
                headers = HttpHeaders.of(HttpHeaders.CONTENT_TYPE to TEXT_PLAIN),
                body = text.toByteArray(Charsets.UTF_8),
            )

        public fun ok(text: String): HttpResponse = text(text)

        public fun status(status: HttpStatus): HttpResponse = HttpResponse(status = status)

        public fun noContent(): HttpResponse = status(HttpStatus.NO_CONTENT)

        /** Streams raw byte chunks, for example for a large file or a custom format. */
        public fun stream(
            chunks: Flow<ByteArray>,
            contentType: String = "application/octet-stream",
            status: HttpStatus = HttpStatus.OK,
        ): HttpResponse = HttpResponse(status, HttpHeaders.of(HttpHeaders.CONTENT_TYPE to contentType), stream = chunks)

        /**
         * Accepts a WebSocket upgrade and runs [handler] for the session. The transport returns 400 if the request is not a valid upgrade.
         * Usually [io.vaxcer.web.routing.RoutesBuilder.webSocket] creates this response.
         */
        public fun webSocket(handler: WebSocketHandler): HttpResponse =
            HttpResponse(HttpStatus(101, "Switching Protocols"), webSocket = handler)
    }
}
