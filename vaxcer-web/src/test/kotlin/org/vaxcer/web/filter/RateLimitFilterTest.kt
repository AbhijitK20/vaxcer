package org.vaxcer.web.filter

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.web.http.HttpHeader
import org.vaxcer.web.http.HttpRequest
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class RateLimitFilterTest {
    private val clock = TestTimeSource()
    private val first = request("first")
    private val second = request("second")
    private val third = request("third")
    private val filter = RateLimitFilter(2, 3.seconds, 2, clock) { it.remoteAddress }

    private fun request(address: String?): HttpRequest = mockk {
        every { remoteAddress } returns address
    }

    @Test
    fun `each key has its own quota and retries use whole seconds rounded up`() {
        assertNull(filter.rejectIfLimited(first))
        assertNull(filter.rejectIfLimited(first))
        clock += 999.milliseconds
        val denied = checkNotNull(filter.rejectIfLimited(first))
        assertEquals(429, denied.status.code)
        assertEquals("3", denied.headers[HttpHeader.RETRY_AFTER])
        assertEquals("no-store", denied.headers[HttpHeader.CACHE_CONTROL])
        assertNull(filter.rejectIfLimited(second))
        clock += 2001.milliseconds
        assertNull(filter.rejectIfLimited(first))
    }

    @Test
    fun `at capacity new keys wait for reset without evicting existing quotas`() {
        assertNull(filter.rejectIfLimited(first))
        assertNull(filter.rejectIfLimited(second))
        assertEquals(429, filter.rejectIfLimited(third)?.status?.code)
        assertNull(filter.rejectIfLimited(second))
        assertNull(filter.rejectIfLimited(request(null)))
        clock += 3.seconds
        assertNull(filter.rejectIfLimited(third))
    }

    @Test
    fun `parallel requests for the same key consume only the available permits`() {
        Executors.newFixedThreadPool(8).use { pool ->
            val requests = List(50) { Callable { filter.rejectIfLimited(first) == null } }
            assertEquals(2, pool.invokeAll(requests).count { it.get() })
        }
    }

    @Test
    fun `parallel registrations share one key limit and one reset time`() {
        val clients = List(8) { request("client-$it") }
        val start = CyclicBarrier(clients.size)
        Executors.newFixedThreadPool(clients.size).use { pool ->
            repeat(2) {
                val calls = clients.map { client ->
                    Callable {
                        start.await()
                        filter.rejectIfLimited(client) == null
                    }
                }
                val admitted = pool.invokeAll(calls).map { it.get() }
                assertEquals(2, admitted.count { it })
                clock += 1500.milliseconds
                clients.forEachIndexed { index, client ->
                    assertEquals(admitted[index], filter.rejectIfLimited(client) == null)
                    assertEquals("2", filter.rejectIfLimited(client)?.headers?.get(HttpHeader.RETRY_AFTER))
                }
                clock += 1500.milliseconds
            }
        }
    }

    @Test
    fun `invalid policies fail when registered`() {
        assertFailsWith<IllegalArgumentException> { RateLimitFilter(0, 1.seconds) }
        assertFailsWith<IllegalArgumentException> { RateLimitFilter(1, Duration.ZERO) }
        assertFailsWith<IllegalArgumentException> { RateLimitFilter(1, Duration.INFINITE) }
        assertFailsWith<IllegalArgumentException> { RateLimitFilter(1, 1.seconds, maxKeys = 0) }
    }
}
