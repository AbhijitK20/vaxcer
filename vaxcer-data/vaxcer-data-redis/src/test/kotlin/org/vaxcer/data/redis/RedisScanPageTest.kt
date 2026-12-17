package org.vaxcer.data.redis

import io.lettuce.core.ScanCursor
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RedisScanPageTest {
    @Test
    fun `when a scan page is empty then only a finished scan drops its cursor`() {
        val empty = ScanCursor("18446744073709551615", false).toScanPage(emptyList<String>())
        assertEquals("18446744073709551615", empty.nextCursor)
        val last = ScanCursor.FINISHED.toScanPage(listOf("key"))
        assertNull(last.nextCursor)
        assertEquals(listOf("key"), last.values)
    }
}
