package org.vaxcer.security

import org.vaxcer.core.Ordered
import org.vaxcer.runtime.currentRequestContext
import org.vaxcer.web.filter.FilterChain
import org.vaxcer.web.filter.WebFilter
import org.vaxcer.web.http.Cookie
import org.vaxcer.web.http.HttpHeader
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.SameSite
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Settings under `vaxcer.session`. vaxcer sends the session ID in a cookie and keeps the values in a [SessionStore].
 *
 * ```toml
 * [vaxcer.session]
 * enabled = true
 * idle-timeout = "30m"
 * absolute-timeout = "8h"
 * ```
 */
public data class SessionProperties(
    val cookieName: String = "VAXCER_SESSION",
    /** A session expires when no request uses it for this time. */
    val idleTimeout: Duration = 30.minutes,
    /** A session expires this long after it was created, even when requests keep using it. */
    val absoluteTimeout: Duration = 8.hours,
    /** Sends the cookie only over HTTPS. Some browsers ignore a secure cookie from `http://localhost`, so set false for local development without HTTPS. */
    val secure: Boolean = true,
    val httpOnly: Boolean = true,
    val sameSite: SameSite = SameSite.LAX,
    val path: String = "/",
    val domain: String? = null,
) {
    init {
        require(idleTimeout.isPositive() && absoluteTimeout.isPositive()) {
            "vaxcer.session.idle-timeout and vaxcer.session.absolute-timeout must be positive"
        }
        cookie("") // Validates the cookie name and attributes at startup.
    }

    internal fun cookie(id: String): Cookie =
        Cookie(cookieName, id, path = path, domain = domain, secure = secure, httpOnly = httpOnly, sameSite = sameSite)

    internal fun expiredCookie(): Cookie = cookie("").copy(maxAge = Duration.ZERO)
}

/**
 * Makes [currentSession] available to handlers and saves the session after the handler returns.
 * A request that does not use the session does not read the store and gets no cookie.
 *
 * `runVaxcer` registers this filter when `vaxcer.session.enabled` is true. With the `vaxcer { }` builder, add it yourself:
 * `filter(SessionFilter(SessionProperties(), InMemorySessionStore()))`.
 */
public class SessionFilter internal constructor(
    private val properties: SessionProperties,
    private val store: SessionStore,
    private val now: () -> Instant,
) : WebFilter, Ordered {
    public constructor(properties: SessionProperties, store: SessionStore) : this(properties, store, Instant::now)

    // Runs after CORS and inside tracing, but around application filters, so that they can use the session.
    override val order: Int = Ordered.HIGHEST + 200

    override suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse {
        val requestedId = request.cookies[properties.cookieName]?.takeIf(Session::isSessionId)
        val scope = SessionScope(requestedId, store, properties, now)
        scope.attach(currentRequestContext())
        val response = chain.proceed(request)
        val cookie = scope.commit()
        return if (scope.used) response.privateCopy(cookie) else response
    }
}

/**
 * Returns a copy of the response with [cookie] and `Cache-Control: private`, so that shared caches do not store a response
 * for one client (RFC 9111 7.3). Keeps `no-store` and `private`, and drops `public`.
 * A handler can reuse its response across requests, so the original stays unchanged.
 */
internal fun HttpResponse.privateCopy(cookie: Cookie?): HttpResponse {
    val headers = headers.copy()
    if (cookie != null) headers.add(HttpHeader.SET_COOKIE, cookie.toSetCookieHeader())
    val directives = headers.getAll(HttpHeader.CACHE_CONTROL).flatMap { it.split(',') }.map(String::trim).filter(String::isNotEmpty)
    val strict = directives.any { it.equals("no-store", ignoreCase = true) || it.substringBefore('=').equals("private", ignoreCase = true) }
    if (!strict) headers[HttpHeader.CACHE_CONTROL] = (listOf("private") + directives.filterNot { it.equals("public", ignoreCase = true) }).joinToString(", ")
    return HttpResponse(status, headers, body, stream, webSocket)
}
