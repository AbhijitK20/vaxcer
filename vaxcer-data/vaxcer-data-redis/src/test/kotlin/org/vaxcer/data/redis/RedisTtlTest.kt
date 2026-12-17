package org.vaxcer.data.redis

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

class RedisTtlTest {
    @Test
    fun `when a positive TTL includes part of a millisecond then expiration rounds up`() {
        assertEquals(1L, 1.nanoseconds.toRedisTtlMillis())
        assertEquals(2L, 1_001.microseconds.toRedisTtlMillis())
        assertEquals(3L, 3.milliseconds.toRedisTtlMillis())
        val longTtl = 1_000_000.days
        assertEquals(longTtl.inWholeMilliseconds, longTtl.toRedisTtlMillis())
    }

    @Test
    fun `when SET has an expiration then the TTL must be finite and positive`() {
        for (invalid in listOf(Duration.ZERO, (-1).nanoseconds, Duration.INFINITE, -Duration.INFINITE)) {
            assertFailsWith<IllegalArgumentException> { invalid.toRedisTtlMillis() }
        }
    }
}
