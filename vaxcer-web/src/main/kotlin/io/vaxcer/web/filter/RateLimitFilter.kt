package io.vaxcer.web.filter

import io.vaxcer.web.http.HttpHeader
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.StandardHttpStatus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Limits each key to [requests] requests per [window] in this filter instance.
 * All keys share a fixed window starting with the first counted request. A null key skips the limit.
 * When the window holds [maxKeys] distinct keys, additional keys receive 429 until the window resets.
 */
public class RateLimitFilter internal constructor(
    private val requests: Int,
    private val window: Duration,
    private val maxKeys: Int,
    private val clock: TimeSource,
    private val key: (HttpRequest) -> String?,
) : WebFilter {
    /** Uses the client address by default. Requests without an address share one key. */
    public constructor(
        requests: Int,
        window: Duration,
        maxKeys: Int = DEFAULT_MAX_KEYS,
        key: (HttpRequest) -> String? = { it.remoteAddress.orEmpty() },
    ) : this(requests, window, maxKeys, TimeSource.Monotonic, key)

    init {
        require(requests > 0) { "Rate limit requests must be positive" }
        require(window.isFinite() && window.isPositive()) { "Rate limit window must be positive and finite" }
        require(maxKeys > 0) { "Rate limit maxKeys must be positive" }
    }

    private val counts = HashMap<String, Int>()
    private var start: TimeMark? = null

    override suspend fun filter(request: HttpRequest, chain: FilterChain): HttpResponse =
        rejectIfLimited(request) ?: chain.proceed(request)

    /** Counts an allowed request. Returns a 429 response with Retry-After when no permit is available. */
    public fun rejectIfLimited(request: HttpRequest): HttpResponse? {
        val caller = key(request) ?: return null
        val wait = acquire(caller)
        if (wait == Duration.ZERO) return null
        val seconds = wait.inWholeSeconds
        val retryAfter = if (seconds.seconds < wait) seconds + 1 else seconds
        return HttpResponse.text("Too many requests", StandardHttpStatus.TOO_MANY_REQUESTS.httpStatus).apply {
            headers[HttpHeader.RETRY_AFTER] = retryAfter.toString()
            headers[HttpHeader.CACHE_CONTROL] = "no-store"
        }
    }

    @Synchronized
    private fun acquire(caller: String): Duration {
        val elapsed = start?.elapsedNow() ?: window
        if (elapsed >= window) {
            counts.clear()
            start = clock.markNow()
        }
        val used = counts[caller] ?: 0
        if (used >= requests || (used == 0 && counts.size >= maxKeys)) return window - elapsed
        counts[caller] = used + 1
        return Duration.ZERO
    }

    public companion object {
        public const val DEFAULT_MAX_KEYS: Int = 4096
    }
}
