package io.vaxcer.web.client

import io.vaxcer.web.http.HttpHeader
import io.vaxcer.web.http.HttpMethod
import kotlinx.coroutines.delay
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Settings for [RetryInterceptor].
 *
 * [maxAttempts] counts the first attempt. The delay before attempt `n + 1` is [initialBackoff] multiplied by
 * [multiplier] `n - 1` times, limited to [maxBackoff], with a random reduction of up to half.
 */
public data class RetryPolicy(
    val maxAttempts: Int = 3,
    val initialBackoff: Duration = 100.milliseconds,
    val maxBackoff: Duration = 2.seconds,
    val multiplier: Double = 2.0,
    /** Response statuses that start another attempt. */
    val statuses: Set<Int> = setOf(502, 503, 504),
    /** Only these methods are retried. The defaults are idempotent, so the server can process them twice safely. */
    val methods: Set<HttpMethod> = setOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS, HttpMethod.PUT, HttpMethod.DELETE),
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1: $maxAttempts" }
        require(!initialBackoff.isNegative() && !maxBackoff.isNegative()) { "Backoff durations must not be negative" }
        require(multiplier >= 1.0) { "multiplier must be at least 1.0: $multiplier" }
    }
}

/**
 * Sends a request again after a connection error, a timeout, or a response with a status in [RetryPolicy.statuses].
 * It does not retry other methods than [RetryPolicy.methods], an open [CircuitBreakerInterceptor], or a response that exceeds the size limit.
 *
 * A `Retry-After` value in seconds replaces the computed delay. If that value exceeds [RetryPolicy.maxBackoff],
 * the interceptor returns the response without another attempt.
 */
public class RetryInterceptor internal constructor(
    private val policy: RetryPolicy,
    private val random: Random,
) : ClientInterceptor {
    public constructor(policy: RetryPolicy = RetryPolicy()) : this(policy, Random.Default)

    override suspend fun intercept(request: ClientRequest, next: ClientExchange): ClientResponse {
        if (request.method !in policy.methods) return next.proceed(request)
        var attempt = 1
        while (true) {
            val wait = try {
                val response = next.proceed(request)
                if (attempt == policy.maxAttempts || response.status.code !in policy.statuses) return response
                val retryAfter = response.headers[HttpHeader.RETRY_AFTER]?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.seconds
                if (retryAfter != null && retryAfter > policy.maxBackoff) return response
                retryAfter ?: backoff(attempt)
            } catch (e: WebClientRequestException) {
                if (attempt == policy.maxAttempts || e.isResponseTooLarge()) throw e
                backoff(attempt)
            }
            delay(wait)
            attempt++
        }
    }

    private fun backoff(attempt: Int): Duration {
        var base = policy.initialBackoff
        repeat(attempt - 1) { base = (base * policy.multiplier).coerceAtMost(policy.maxBackoff) }
        base = base.coerceAtMost(policy.maxBackoff)
        // Spread retries from many clients so that they do not reach a recovering server at the same moment.
        return base * (0.5 + random.nextDouble() / 2)
    }
}

/** Settings for [CircuitBreakerInterceptor]. */
public data class CircuitBreakerPolicy(
    /** Consecutive failures to one host that open the circuit. */
    val failureThreshold: Int = 5,
    /** Time that an open circuit rejects requests before it lets one trial request through. */
    val openDuration: Duration = 30.seconds,
    /** Response statuses that count as failures. Connection errors and timeouts always count. */
    val failureStatuses: Set<Int> = setOf(500, 502, 503, 504),
) {
    init {
        require(failureThreshold >= 1) { "failureThreshold must be at least 1: $failureThreshold" }
        require(openDuration.isPositive()) { "openDuration must be positive: $openDuration" }
    }
}

/** An open circuit rejected the request without sending it. */
public class CircuitBreakerOpenException(
    public val method: HttpMethod,
    public val uri: URI,
) : WebClientException("$method $uri was not sent because the circuit for ${uri.scheme}://${uri.authority} is open")

/**
 * Stops sending requests to a host after [CircuitBreakerPolicy.failureThreshold] consecutive failures.
 * Each scheme, host, and port has its own circuit.
 *
 * While the circuit is open, requests fail at once with [CircuitBreakerOpenException]. After
 * [CircuitBreakerPolicy.openDuration], one trial request goes through. Its success closes the circuit, and its failure opens it again.
 */
public class CircuitBreakerInterceptor internal constructor(
    private val policy: CircuitBreakerPolicy,
    private val nanoTime: () -> Long,
) : ClientInterceptor {
    public constructor(policy: CircuitBreakerPolicy = CircuitBreakerPolicy()) : this(policy, System::nanoTime)

    private val circuits = ConcurrentHashMap<String, Circuit>()

    override suspend fun intercept(request: ClientRequest, next: ClientExchange): ClientResponse {
        val uri = request.url
        val circuit = circuits.computeIfAbsent("${uri.scheme}://${uri.authority}") { Circuit() }
        val trial = circuit.tryAcquire() ?: throw CircuitBreakerOpenException(request.method, uri)
        val response = try {
            next.proceed(request)
        } catch (e: WebClientRequestException) {
            // The host answered an oversized response, so neither count it as a failure nor let it close the circuit.
            circuit.release(trial, failed = if (e.isResponseTooLarge()) null else true)
            throw e
        } catch (e: Throwable) {
            // Cancellation and interceptor errors say nothing about the host. Free the trial slot without counting them.
            circuit.release(trial, failed = null)
            throw e
        }
        circuit.release(trial, failed = response.status.code in policy.failureStatuses)
        return response
    }

    private inner class Circuit {
        private var failures = 0
        private var openedAt: Long? = null
        private var trialInFlight = false

        /** Returns null if the circuit rejects the request, true for the trial request, and false otherwise. */
        @Synchronized
        fun tryAcquire(): Boolean? {
            val opened = openedAt ?: return false
            if (trialInFlight || nanoTime() - opened < policy.openDuration.inWholeNanoseconds) return null
            trialInFlight = true
            return true
        }

        /**
         * A null [failed] leaves the circuit unchanged. Only the trial frees the trial slot, and a request
         * admitted before the circuit opened does not change an open circuit.
         */
        @Synchronized
        fun release(trial: Boolean, failed: Boolean?) {
            if (trial) trialInFlight = false else if (openedAt != null) return
            when (failed) {
                null -> Unit
                false -> {
                    failures = 0
                    openedAt = null
                }
                true -> {
                    failures++
                    if (trial || failures >= policy.failureThreshold) openedAt = nanoTime()
                }
            }
        }
    }
}

private fun Throwable.isResponseTooLarge(): Boolean = generateSequence(this) { it.cause }.any { it is ResponseTooLargeException }
