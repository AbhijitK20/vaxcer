package io.vaxcer.openapi

import io.vaxcer.security.AccessMode
import io.vaxcer.security.AccessPolicy
import io.vaxcer.web.routing.Route

// This file is a separate class so that applications without vaxcer-security never load it.

/**
 * Routes whose `@AccessPolicy` is PUBLIC and that have no configured rule, which takes precedence over the annotation.
 * Call it only when `vaxcer.security.enabled` is true, because only then is vaxcer-security on the classpath.
 */
internal fun publicAnnotatedRoutes(routes: List<Route>, configured: Set<String>): Set<String> = routes.mapNotNullTo(HashSet()) { route ->
    val key = "${route.method.name} ${route.pattern.raw}"
    key.takeIf { it !in configured && route.handler.handlerInfo?.findAnnotation<AccessPolicy>()?.access == AccessMode.PUBLIC }
}
