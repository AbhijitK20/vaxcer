package org.vaxcer.web.routing

import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.websocket.WebSocketHandler
import org.vaxcer.web.websocket.isWebSocketUpgrade

@DslMarker
public annotation class VaxcerDsl

/**
 * Registers routes with lambdas. Use it in tests or applications that define routes without controller annotations.
 *
 * ```
 * routes {
 *     get("/hello") { HttpResponse.ok("hello") }
 *     prefix("/users") {
 *         get("/{id}") { req -> HttpResponse.ok(req.pathVariable("id")) }
 *     }
 * }
 * ```
 */
@VaxcerDsl
public class RoutesBuilder internal constructor(
    private val router: Router,
    private val basePath: String,
) {
    /** When [streamingBody] is true, the transport delivers incoming chunks through [HttpRequest.bodyStream]. */
    public fun route(method: HttpMethod, path: String, streamingBody: Boolean = false, handler: suspend (HttpRequest) -> HttpResponse) {
        val routeHandler = if (streamingBody) RouteHandler.streaming(handler) else RouteHandler { handler(it) }
        router.add(method, join(basePath, path), routeHandler)
    }

    public fun get(path: String, handler: suspend (HttpRequest) -> HttpResponse): Unit = route(HttpMethod.GET, path, false, handler)
    public fun post(path: String, streamingBody: Boolean = false, handler: suspend (HttpRequest) -> HttpResponse): Unit =
        route(HttpMethod.POST, path, streamingBody, handler)
    public fun put(path: String, streamingBody: Boolean = false, handler: suspend (HttpRequest) -> HttpResponse): Unit =
        route(HttpMethod.PUT, path, streamingBody, handler)
    public fun patch(path: String, streamingBody: Boolean = false, handler: suspend (HttpRequest) -> HttpResponse): Unit =
        route(HttpMethod.PATCH, path, streamingBody, handler)
    public fun delete(path: String, handler: suspend (HttpRequest) -> HttpResponse): Unit = route(HttpMethod.DELETE, path, false, handler)

    /**
     * Accepts WebSocket connections at [path]. Filters and the route access policy run for the upgrade request.
     * A GET request without an upgrade receives 426 Upgrade Required.
     *
     * ```
     * webSocket("/echo") { session ->
     *     for (message in session.incoming) {
     *         if (message is WebSocketMessage.Text) session.send(message.text)
     *     }
     * }
     * ```
     */
    public fun webSocket(path: String, handler: WebSocketHandler) {
        route(HttpMethod.GET, path) { request ->
            if (isWebSocketUpgrade(request)) {
                HttpResponse.webSocket(handler)
            } else {
                HttpResponse(HttpStatus.valueOf(426), HttpHeaders.of("Upgrade" to "websocket"))
            }
        }
    }

    /** Routes registered so far, including those from other builders. Read it when handling a request to see every route. */
    public val registeredRoutes: List<Route> get() = router.routes

    public fun prefix(path: String, block: RoutesBuilder.() -> Unit) {
        RoutesBuilder(router, join(basePath, path)).block()
    }

    private fun join(base: String, path: String): String {
        val b = base.trimEnd('/')
        val p = if (path.startsWith("/")) path else "/$path"
        return if (b.isEmpty()) p else b + p
    }
}

public fun Router.routes(block: RoutesBuilder.() -> Unit): Router = apply { RoutesBuilder(this, "").block() }
