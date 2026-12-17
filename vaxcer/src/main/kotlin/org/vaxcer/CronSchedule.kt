package org.vaxcer

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Month
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.NavigableSet
import java.util.TreeSet

/** A five-field numeric cron expression with minute precision. */
internal class CronSchedule private constructor(
    private val minutes: NavigableSet<Int>,
    private val hours: NavigableSet<Int>,
    private val days: Set<Int>,
    private val months: Set<Int>,
    private val weekdays: Set<Int>,
    private val requireBothDays: Boolean,
) {
    /** Returns the first match strictly after [after], or null if clock changes skip every match in [zone]. */
    fun nextAfter(after: Instant, zone: ZoneId): Instant? {
        val rules = zone.rules
        var start = after.plusNanos(1)
        val lastYear = start.atZone(zone).year.toLong() + 400
        while (true) {
            val offset = rules.getOffset(start)
            val local = LocalDateTime.ofInstant(start, offset)
            // Gregorian dates and recurring zone transitions repeat after 400 years.
            if (local.year > lastYear) return null
            val candidate = nextLocalMinute(local).toInstant(offset)
            val transition = rules.nextTransition(start)
            if (transition == null || candidate < transition.instant) return candidate

            // Search each offset separately. This skips gaps and visits repeated minutes in instant order.
            start = transition.instant
        }
    }

    private fun nextLocalMinute(start: LocalDateTime): LocalDateTime {
        val minuteStart = start.truncatedTo(ChronoUnit.MINUTES)
        val first = if (minuteStart == start) start else minuteStart.plusMinutes(1)
        val firstDate = first.toLocalDate()
        var date = firstDate
        while (true) {
            if (date.monthValue !in months) {
                date = date.withDayOfMonth(1).plusMonths(1)
                continue
            }
            if (matchesDay(date)) {
                val earliestHour = if (date == firstDate) first.hour else 0
                for (hour in hours.tailSet(earliestHour)) {
                    val earliestMinute = if (date == firstDate && hour == first.hour) first.minute else 0
                    val minute = minutes.ceiling(earliestMinute) ?: continue
                    return date.atTime(hour, minute)
                }
            }
            date = date.plusDays(1)
        }
    }

    private fun matchesDay(date: LocalDate): Boolean {
        val dayMatches = date.dayOfMonth in days
        val weekdayMatches = date.dayOfWeek.value % 7 in weekdays
        return if (requireBothDays) dayMatches && weekdayMatches else dayMatches || weekdayMatches
    }

    companion object {
        private val whitespace = Regex("""\s+""")
        private val item = Regex("""(\*|[0-9]+(?:-[0-9]+)?)(?:/([0-9]+))?""")

        fun parse(expression: String): CronSchedule {
            val fields = expression.trim().split(whitespace)
            require(fields.size == 5) {
                "Cron expression must have five fields: minute hour day-of-month month day-of-week"
            }
            val minutes = parseField(fields[0], 0..59, "minute")
            val hours = parseField(fields[1], 0..23, "hour")
            val days = parseField(fields[2], 1..31, "day-of-month")
            val months = parseField(fields[3], 1..12, "month")
            val weekdays = parseField(fields[4], 0..7, "day-of-week").mapTo(mutableSetOf()) { it % 7 }
            // Traditional cron combines the two day fields with AND when either starts with '*'.
            val requireBothDays = fields[2].startsWith('*') || fields[4].startsWith('*')
            require(!requireBothDays || months.any { month -> days.any { it <= Month.of(month).maxLength() } }) {
                "Cron expression has no matching calendar date: $expression"
            }
            return CronSchedule(minutes, hours, days, months, weekdays, requireBothDays)
        }

        private fun parseField(field: String, allowed: IntRange, name: String): NavigableSet<Int> {
            val values = TreeSet<Int>()
            for (part in field.split(',')) {
                val match = requireNotNull(item.matchEntire(part)) { "Invalid cron $name field: $field" }
                val (span, increment) = match.destructured
                val range = if (span == "*") {
                    allowed
                } else {
                    val first = span.substringBefore('-').toIntOrNull()
                    val last = span.substringAfter('-').toIntOrNull()
                    require(first != null && last != null && first in allowed && last in first..allowed.last) {
                        "Invalid cron $name range: $span (expected $allowed)"
                    }
                    first..last
                }
                val step = if (increment.isEmpty()) 1 else increment.toIntOrNull()
                require(step != null && step > 0 && (increment.isEmpty() || span == "*" || '-' in span)) {
                    "Invalid cron $name step: $part (expected a wildcard or range and a positive step)"
                }
                values.addAll(range step step)
            }
            return values
        }
    }
}
