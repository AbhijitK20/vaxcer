package org.vaxcer.security

import org.vaxcer.runtime.currentRequestContext
import org.vaxcer.runtime.currentRequestContextOrNull
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.routing.Route
import org.vaxcer.web.routing.RouteAccess
import org.vaxcer.web.routing.RouteContributor
import org.vaxcer.web.routing.RoutesBuilder
import java.util.concurrent.ConcurrentHashMap

/** User identity from a token whose signature and claims have been verified. */
public data class SecurityPrincipal(val subject: String, val scopes: Set<String>, val roles: Set<String>)

private const val PRINCIPAL_KEY = "org.vaxcer.security.principal"

/** Authentication details for the current request, or null on public routes and outside a request. */
public suspend fun currentPrincipalOrNull(): SecurityPrincipal? =
    currentRequestContextOrNull()?.get(PRINCIPAL_KEY) as? SecurityPrincipal

/**
 * Looks up the access policy by the matched route's registered method and path, then by its [AccessPolicy] annotation.
 * Routes without a policy deny access.
 */
public class JwtRouteAccess internal constructor(
    rules: List<SecurityRule>,
    private val verify: suspend (String) -> SecurityPrincipal?,
) : RouteAccess, RouteContributor {
    public constructor(properties: SecurityProperties) : this(properties.routes, JwtVerifier(properties)::verify)

    private val rules = rules.associateBy { it.method to it.path }.also {
        require(it.size == rules.size) { "Multiple access policies specify the same HTTP method and route path" }
    }
    private val resolved = ConcurrentHashMap<Route, ResolvedRule>()
    private var registeredRoutes: RoutesBuilder? = null

    override fun register(routes: RoutesBuilder) {
        registeredRoutes = routes
    }

    /** Checks every [AccessPolicy] annotation before the server binds, so that an invalid policy fails startup. */
    override fun afterRoutesRegistered() {
        registeredRoutes?.registeredRoutes?.forEach(::ruleFor)
    }

    private fun ruleFor(route: Route): SecurityRule? = resolved.computeIfAbsent(route) {
        val configured = rules[route.method to route.pattern.raw]
        val info = route.handler.handlerInfo
        val annotation = if (configured == null) info?.findAnnotation<AccessPolicy>() else null
        ResolvedRule(configured ?: annotation?.let {
            try {
                SecurityRule(route.method, route.pattern.raw, it.access, it.scopes.toSet(), it.roles.toSet())
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("@AccessPolicy on $info is invalid: ${e.message}", e)
            }
        })
    }.rule

    override suspend fun authorize(request: HttpRequest, route: Route): HttpResponse? =
        authorize(ruleFor(route), request.headers.getAll("Authorization"))

    /** Apply an exact configured rule to a protocol endpoint and store the principal in its request context. */
    public suspend fun authorize(method: HttpMethod, path: String, authorization: List<String>): HttpStatus? =
        authorize(rules[method to path], authorization)?.status

    private suspend fun authorize(rule: SecurityRule?, headers: List<String>): HttpResponse? {
        if (rule?.access == AccessMode.PUBLIC) return null
        if (headers.isEmpty()) return challenge(HttpStatus.UNAUTHORIZED, "Bearer")
        val token = headers.singleOrNull()?.let { BEARER.matchEntire(it)?.groupValues?.get(1) }
        val principal = token?.let { verify(it) } ?: return challenge(HttpStatus.UNAUTHORIZED, "Bearer error=\"invalid_token\"")
        if (rule == null || !principal.scopes.containsAll(rule.scopes) || !principal.roles.containsAll(rule.roles)) {
            return challenge(HttpStatus.FORBIDDEN, "Bearer error=\"insufficient_scope\"")
        }
        currentRequestContext()[PRINCIPAL_KEY] = principal
        return null
    }

    private fun challenge(status: HttpStatus, value: String): HttpResponse =
        HttpResponse(status, HttpHeaders.of("WWW-Authenticate" to value))

    private class ResolvedRule(val rule: SecurityRule?)

    private companion object {
        val BEARER = Regex("""Bearer +([^\s,]+)""", RegexOption.IGNORE_CASE)
    }
}
