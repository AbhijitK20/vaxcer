package org.vaxcer.web.routing

import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.mvc.HandlerInfo

/** A handler registered with the router. Annotated controller methods are converted into this form. */
public fun interface RouteHandler {
    public suspend fun handle(request: HttpRequest): HttpResponse

    /** When true, the transport exposes the body through [HttpRequest.bodyStream] as chunks arrive. */
    public val streamingBody: Boolean get() = false

    /** The controller method behind this handler, or null for a lambda route. API documentation generators read it. */
    public val handlerInfo: HandlerInfo? get() = null

    public companion object {
        /** A handler that accepts a streaming request body. */
        public fun streaming(handler: suspend (HttpRequest) -> HttpResponse): RouteHandler = object : RouteHandler {
            override val streamingBody: Boolean get() = true
            override suspend fun handle(request: HttpRequest): HttpResponse = handler(request)
        }
    }
}
