package org.vaxcer.web.annotation

import org.vaxcer.web.filter.RateLimitFilter

/**
 * Allows [requests] calls per client address in a [windowSeconds] window on this handler.
 * Each application instance tracks up to [maxKeys] addresses per handler.
 * Use [RateLimitFilter] to choose another key or limit lambda routes.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class RateLimit(
    val requests: Int,
    val windowSeconds: Int = 60,
    val maxKeys: Int = RateLimitFilter.DEFAULT_MAX_KEYS,
)
