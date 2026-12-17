package org.vaxcer.core.convert

import java.math.BigDecimal
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.toKotlinDuration
import java.time.Duration as JavaDuration

/**
 * Converts strings to simple types for request parameters and configuration properties.
 *
 * Supports String, numeric types, Boolean (true/false/yes/no/on/off/1/0), Char, BigDecimal, BigInteger, UUID, case-insensitive enums,
 * java.time dates and times, Duration (`500ms`, `30s`, `5m`, `1h`, `2d`, ISO-8601 `PT30S`), and [DataSize] (`10MB`).
 */
public object StringConverters {
    private val converters: Map<KClass<*>, (String) -> Any> = mapOf(
        String::class to { s: String -> s },
        Int::class to { s: String -> s.trim().toInt() },
        Long::class to { s: String -> s.trim().toLong() },
        Short::class to { s: String -> s.trim().toShort() },
        Byte::class to { s: String -> s.trim().toByte() },
        Double::class to { s: String -> s.trim().toDouble() },
        Float::class to { s: String -> s.trim().toFloat() },
        Boolean::class to ::parseBoolean,
        Char::class to { s: String -> s.singleOrNull() ?: throw IllegalArgumentException("Expected a single character") },
        BigDecimal::class to { s: String -> BigDecimal(s.trim()) },
        BigInteger::class to { s: String -> BigInteger(s.trim()) },
        UUID::class to { s: String -> UUID.fromString(s.trim()) },
        LocalDate::class to { s: String -> LocalDate.parse(s.trim()) },
        LocalDateTime::class to { s: String -> LocalDateTime.parse(s.trim()) },
        LocalTime::class to { s: String -> LocalTime.parse(s.trim()) },
        Instant::class to { s: String -> Instant.parse(s.trim()) },
        OffsetDateTime::class to { s: String -> OffsetDateTime.parse(s.trim()) },
        ZonedDateTime::class to { s: String -> ZonedDateTime.parse(s.trim()) },
        JavaDuration::class to ::parseJavaDuration,
        Duration::class to { s: String -> parseJavaDuration(s).toKotlinDuration() },
        DataSize::class to DataSize::parse,
    )

    public fun converterFor(type: KClass<*>): ((String) -> Any)? {
        converters[type]?.let { return it }
        if (type.java.isEnum) return enumConverter(type.java)
        return null
    }

    public fun isSimple(type: KClass<*>): Boolean = converterFor(type) != null

    private fun parseBoolean(value: String): Boolean = when (value.trim().lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> throw IllegalArgumentException("Expected a boolean value")
    }

    private val DURATION = Regex("""^(-?\d+)\s*(ns|us|ms|s|m|h|d)?$""", RegexOption.IGNORE_CASE)

    /** A duration with no unit is in milliseconds. */
    private fun parseJavaDuration(value: String): JavaDuration {
        val text = value.trim()
        if (text.startsWith("P", ignoreCase = true) || text.startsWith("-P", ignoreCase = true)) return JavaDuration.parse(text)
        val match = DURATION.matchEntire(text) ?: throw IllegalArgumentException("Invalid duration. Examples: 500ms, 30s, 5m, 1h, 2d, PT30S")
        val amount = match.groupValues[1].toLong()
        return when (match.groupValues[2].lowercase()) {
            "ns" -> JavaDuration.ofNanos(amount)
            "us" -> JavaDuration.ofNanos(amount * 1_000)
            "", "ms" -> JavaDuration.ofMillis(amount)
            "s" -> JavaDuration.ofSeconds(amount)
            "m" -> JavaDuration.ofMinutes(amount)
            "h" -> JavaDuration.ofHours(amount)
            else -> JavaDuration.ofDays(amount)
        }
    }

    private fun enumConverter(type: Class<*>): (String) -> Any {
        val constants = type.enumConstants.associateBy { (it as Enum<*>).name }
        // Ignore separators so kebab-case property values such as `read-only` match enum constants.
        val loose = type.enumConstants.associateBy { normalize((it as Enum<*>).name) }
        return { value ->
            constants[value.trim()] ?: loose[normalize(value)]
                ?: throw IllegalArgumentException("Allowed values: ${constants.keys.joinToString()}")
        }
    }

    private fun normalize(name: String) = name.trim().lowercase().replace("-", "").replace("_", "")
}

/** Size in bytes, for example `512`, `10KB`, `5MB`, or `1GB` (1KB = 1024B). */
public class DataSize private constructor(public val bytes: Long) : Comparable<DataSize> {
    public val intBytes: Int get() = Math.toIntExact(bytes)

    override fun compareTo(other: DataSize): Int = bytes.compareTo(other.bytes)
    override fun equals(other: Any?): Boolean = other is DataSize && other.bytes == bytes
    override fun hashCode(): Int = bytes.hashCode()
    override fun toString(): String = "${bytes}B"

    public companion object {
        private val PATTERN = Regex("""^(\d+)\s*(B|KB|MB|GB|TB)?$""", RegexOption.IGNORE_CASE)

        public fun ofBytes(bytes: Long): DataSize = DataSize(bytes.also { require(it >= 0) { "Negative size: $it" } })
        public fun ofKilobytes(kb: Long): DataSize = ofBytes(kb * 1024)
        public fun ofMegabytes(mb: Long): DataSize = ofBytes(mb * 1024 * 1024)

        public fun parse(text: String): DataSize {
            val match = PATTERN.matchEntire(text.trim()) ?: throw IllegalArgumentException("Invalid size. Examples: 512, 10KB, 5MB")
            val amount = match.groupValues[1].toLong()
            val multiplier = when (match.groupValues[2].uppercase()) {
                "", "B" -> 1L
                "KB" -> 1024L
                "MB" -> 1024L * 1024
                "GB" -> 1024L * 1024 * 1024
                else -> 1024L * 1024 * 1024 * 1024
            }
            return ofBytes(Math.multiplyExact(amount, multiplier))
        }
    }
}
