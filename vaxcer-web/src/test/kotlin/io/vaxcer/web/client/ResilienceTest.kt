package io.vaxcer.web.client

import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.json.JacksonJsonCodec
import io.vaxcer.web.json.defaultJsonMapper
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ConnectException
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ResilienceTest {
    private val codec = JacksonJsonCodec(defaultJsonMapper())
    private val client = WebClient.create("https://api.example.com", codec)
    // A random value of 1.0 removes the jitter, so each delay equals the computed backoff.
    private val noJitter = object : Random() {
        override fun nextBits(bitCount: Int): Int = error("unused")
        override fun nextDouble(): Double = 1.0
    }

    /** Returns or throws the next prepared outcome for each attempt. */
    private class Script(vararg outcomes: Any) : ClientExchange {
        private val remaining = ArrayDeque(outcomes.toList())
        var calls = 0

        override suspend fun proceed(request: ClientRequest): ClientResponse {
            calls++
            return when (val next = remaining.removeFirst()) {
                is Throwable -> throw next
                else -> next as ClientResponse
            }
        }
    }

    private fun response(status: Int, vararg headers: Pair<String, String>) =
        ClientResponse(io.vaxcer.web.http.HttpMethod.GET, client.resolve("/items"), HttpStatus.valueOf(status), HttpHeaders.of(*headers), ByteArray(0), codec)

    private fun connectionError() = WebClientRequestException(io.vaxcer.web.http.HttpMethod.GET, client.resolve("/items"), "refused", ConnectException())

    @Test
    fun `when a GET request fails twice then the third attempt runs after exponential backoff`() = runTest {
        val retry = RetryInterceptor(RetryPolicy(maxAttempts = 3, initialBackoff = 100.milliseconds, multiplier = 2.0), noJitter)
        val script = Script(connectionError(), response(503), response(200))

        assertEquals(200, retry.intercept(client.get("/items"), script).status.code)
        assertEquals(3, script.calls)
        assertEquals(300, currentTime)
    }

    @Test
    fun `when every attempt fails then the last outcome is returned or thrown`() = runTest {
        val retry = RetryInterceptor(RetryPolicy(maxAttempts = 2), noJitter)

        assertEquals(503, retry.intercept(client.get("/items"), Script(response(503), response(503))).status.code)
        assertFailsWith<WebClientRequestException> { retry.intercept(client.get("/items"), Script(response(502), connectionError())) }
    }

    @Test
    fun `when a request is not idempotent or the body is too large then it is not retried`() = runTest {
        val retry = RetryInterceptor(RetryPolicy(), noJitter)
        val post = Script(response(503))
        val tooLarge = WebClientRequestException(io.vaxcer.web.http.HttpMethod.GET, client.resolve("/items"), "too large", IOException(ResponseTooLargeException("limit")))

        assertEquals(503, retry.intercept(client.post("/items"), post).status.code)
        assertEquals(1, post.calls)
        assertFailsWith<WebClientRequestException> { retry.intercept(client.get("/items"), Script(tooLarge)) }
    }

    @Test
    fun `when Retry-After fits the maximum backoff then it sets the delay, otherwise the response returns`() = runTest {
        val retry = RetryInterceptor(RetryPolicy(maxBackoff = 2.seconds), noJitter)

        assertEquals(200, retry.intercept(client.get("/items"), Script(response(503, "Retry-After" to "1"), response(200))).status.code)
        assertEquals(1000, currentTime)
        val tooLong = Script(response(503, "Retry-After" to "60"))
        assertEquals(503, retry.intercept(client.get("/items"), tooLong).status.code)
        assertEquals(1, tooLong.calls)
    }

    @Test
    fun `when failures reach the threshold then the circuit opens and one trial closes it again`() = runTest {
        var now = 0L
        val breaker = CircuitBreakerInterceptor(CircuitBreakerPolicy(failureThreshold = 2, openDuration = 10.seconds)) { now }
        val request = { client.get("/items") }

        assertEquals(500, breaker.intercept(request(), Script(response(500))).status.code)
        assertFailsWith<WebClientRequestException> { breaker.intercept(request(), Script(connectionError())) }
        assertFailsWith<CircuitBreakerOpenException> { breaker.intercept(request(), Script()) }

        now += 10.seconds.inWholeNanoseconds
        assertEquals(503, breaker.intercept(request(), Script(response(503))).status.code)
        assertFailsWith<CircuitBreakerOpenException> { breaker.intercept(request(), Script()) }

        now += 10.seconds.inWholeNanoseconds
        assertEquals(200, breaker.intercept(request(), Script(response(200))).status.code)
        assertEquals(200, breaker.intercept(request(), Script(response(200))).status.code)
    }

    @Test
    fun `when one host fails then requests to another host still go through`() = runTest {
        val breaker = CircuitBreakerInterceptor(CircuitBreakerPolicy(failureThreshold = 1)) { 0L }

        breaker.intercept(client.get("/items"), Script(response(500)))
        assertFailsWith<CircuitBreakerOpenException> { breaker.intercept(client.get("/items"), Script()) }
        assertEquals(200, breaker.intercept(client.get("https://other.example.com/items"), Script(response(200))).status.code)
    }
}
