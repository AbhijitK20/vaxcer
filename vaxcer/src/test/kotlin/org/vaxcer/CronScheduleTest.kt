package org.vaxcer

import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CronScheduleTest {
    private val newYork = ZoneId.of("America/New_York")

    @Test
    fun `next run uses the selected zone and skips the current minute`() {
        val schedule = CronSchedule.parse("0 3 * * *")
        val seoul = ZoneId.of("Asia/Seoul")
        val scheduled = Instant.parse("2025-01-01T18:00:00Z")
        assertEquals(scheduled, schedule.nextAfter(scheduled.minusNanos(1), seoul))
        assertEquals(Instant.parse("2025-01-02T18:00:00Z"), schedule.nextAfter(scheduled, seoul))
        assertEquals(Instant.parse("2025-01-02T03:00:00Z"), schedule.nextAfter(scheduled, ZoneOffset.UTC))
    }

    @Test
    fun `values in lists ranges and steps match in chronological order`() {
        val schedule = CronSchedule.parse("  45,5-15/5\t1-3/2 * 1,3 * ")
        val start = Instant.parse("2025-01-31T03:05:42Z")
        val next = schedule.nextAfter(start, ZoneOffset.UTC)
        assertEquals(Instant.parse("2025-01-31T03:10:00Z"), next)
        val lastJanuaryRun = Instant.parse("2025-01-31T03:45:00Z")
        assertEquals(Instant.parse("2025-03-01T01:05:00Z"), schedule.nextAfter(lastJanuaryRun, ZoneOffset.UTC))
    }

    @Test
    fun `two restricted day fields match either day and both Sunday numbers are supported`() {
        for (sunday in listOf(0, 7)) {
            val schedule = CronSchedule.parse("0 0 13 * $sunday")
            val sundayRun = assertNotNull(schedule.nextAfter(Instant.parse("2025-02-08T00:00:00Z"), ZoneOffset.UTC))
            assertEquals(Instant.parse("2025-02-09T00:00:00Z"), sundayRun)
            assertEquals(Instant.parse("2025-02-13T00:00:00Z"), schedule.nextAfter(sundayRun, ZoneOffset.UTC))
        }
        val schedule = CronSchedule.parse("0 0 31 2 1")
        val firstMonday = schedule.nextAfter(Instant.parse("2025-02-01T00:00:00Z"), ZoneOffset.UTC)
        assertEquals(Instant.parse("2025-02-03T00:00:00Z"), firstMonday)
    }

    @Test
    fun `a wildcard step in a day field requires both day fields to match`() {
        val schedule = CronSchedule.parse("0 0 */2 * 1")
        val next = schedule.nextAfter(Instant.parse("2025-02-03T00:00:00Z"), ZoneOffset.UTC)
        assertEquals(Instant.parse("2025-02-17T00:00:00Z"), next)
    }

    @Test
    fun `a leap day schedule passes over a non-leap century`() {
        val schedule = CronSchedule.parse("0 0 29 2 *")
        val next = schedule.nextAfter(Instant.parse("2096-02-29T00:00:00Z"), ZoneOffset.UTC)
        assertEquals(Instant.parse("2104-02-29T00:00:00Z"), next)
    }

    @Test
    fun `spring clock change skips the missing local minute`() {
        val schedule = CronSchedule.parse("30 2 * * *")
        val next = schedule.nextAfter(Instant.parse("2025-03-09T05:00:00Z"), newYork)
        assertEquals(Instant.parse("2025-03-10T06:30:00Z"), next)
    }

    @Test
    fun `a schedule entirely inside recurring clock gaps has no future run`() {
        val schedule = CronSchedule.parse("30 2 8-14 3 */7")
        assertNull(schedule.nextAfter(Instant.parse("2025-01-01T00:00:00Z"), newYork))
    }

    @Test
    fun `autumn clock change visits both occurrences of each local minute in instant order`() {
        val schedule = CronSchedule.parse("5,35 1 * * *")
        var after = Instant.parse("2025-11-02T05:00:00Z")
        for (expected in listOf("05:05", "05:35", "06:05", "06:35")) {
            after = assertNotNull(schedule.nextAfter(after, newYork))
            assertEquals(Instant.parse("2025-11-02T${expected}:00Z"), after)
        }
    }

    @Test
    fun `invalid fields and impossible calendar dates fail at registration`() {
        val invalid = listOf(
            "", "* * * *", "0 * * * * *", "* * * * MON", "60 * * * *", "* 24 * * *",
            "* * 0 * *", "* * * 13 *", "* * * * 8", "*/0 * * * *", "5/2 * * * *",
            "*/-1 * * * *", "10-5 * * * *", "1,,2 * * * *", "1, * * * *",
            "1-3/2/2 * * * *", "+1 * * * *", "99999999999 * * * *", "0 0 31 4 *",
        )
        for (expression in invalid) {
            assertFailsWith<IllegalArgumentException>(expression) { CronSchedule.parse(expression) }
        }
    }
}
