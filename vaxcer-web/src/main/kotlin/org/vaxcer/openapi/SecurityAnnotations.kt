package org.vaxcer.openapi

import org.vaxcer.security.AccessMode
import org.vaxcer.security.AccessPolicy
import org.vaxcer.web.routing.Route

/**
 * Routes whose `@AccessPolicy` is PUBLIC and that have no configured rule, which takes precedence over the annotation.
 */
internal fun publicAnnotatedRoutes(routes: List<Route>, configured: Set<String>): Set<String> = routes.mapNotNullTo(HashSet()) { route ->
    val key = "${route.method.name} ${route.pattern.raw}"
    key.takeIf { it !in configured && route.handler.handlerInfo?.findAnnotation<AccessPolicy>()?.access == AccessMode.PUBLIC }
}
