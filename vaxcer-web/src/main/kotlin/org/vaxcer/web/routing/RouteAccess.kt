package org.vaxcer.web.routing

import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse

/** Access policy for a matched route. Returns null to permit the request or a response to deny it. */
public fun interface RouteAccess {
    public suspend fun authorize(request: HttpRequest, route: Route): HttpResponse?
}
