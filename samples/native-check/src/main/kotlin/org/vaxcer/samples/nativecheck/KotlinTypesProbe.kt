@file:Suppress("DEPRECATION") // Exercise the legacy controller marker in the native image.

package org.vaxcer.samples.nativecheck

import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.PostMapping
import org.vaxcer.web.annotation.RequestBody
import org.vaxcer.web.annotation.RequestMapping
import org.vaxcer.web.annotation.RestController
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

// Kotlin standard types that Jackson reaches by reflection. verify.py compares each response with the JVM response.
data class DurationBox(val value: Duration)
data class UIntBox(val value: UInt, val big: ULong)
data class CharBox(val value: Char)
data class RangeBox(val value: IntRange)
data class ArraysBox(val ints: IntArray, val strings: Array<String>)
data class IndexedBox(val value: List<IndexedValue<String>>)
data class PairListBox(val value: List<Pair<String, Int>>)
data class UuidBox(val value: Uuid)
data class RegexBox(val value: Regex)
data class NullableBox(val value: Duration?)
@JvmInline value class Sku(val code: String)
data class SkuBox(val value: Sku)
data class MoreRangesBox(val longs: LongRange, val chars: CharRange, val doubles: ClosedFloatingPointRange<Double>)
data class InstantBox(val value: kotlin.time.Instant)

@RestController
@RequestMapping("/probe")
class KotlinTypesProbe {
    @GetMapping("/duration") fun duration() = DurationBox(1500.milliseconds)
    @GetMapping("/uint") fun uint() = UIntBox(7u, 9uL)
    @GetMapping("/char") fun char() = CharBox('x')
    @GetMapping("/range") fun range() = RangeBox(1..3)
    @GetMapping("/arrays") fun arrays() = ArraysBox(intArrayOf(1, 2), arrayOf("a"))
    @GetMapping("/indexed") fun indexed() = IndexedBox(listOf("a", "b").withIndex().toList())
    @GetMapping("/pairs") fun pairs() = PairListBox(listOf("a" to 1))
    @GetMapping("/uuid") fun uuid() = UuidBox(Uuid.parse("550e8400-e29b-41d4-a716-446655440000"))
    @GetMapping("/regex") fun regex() = RegexBox(Regex("a+"))
    @GetMapping("/nullable") fun nullable() = NullableBox(null)
    @GetMapping("/sku") fun sku() = SkuBox(Sku("S-1"))
    @GetMapping("/reversed") fun reversed(): List<Int> = listOf(1, 2, 3).asReversed()
    @GetMapping("/deque") fun deque(): List<Int> = ArrayDeque(listOf(1, 2))
    @GetMapping("/sequence-list") fun sequenceList(): List<Int> = generateSequence(1) { it + 1 }.take(3).toList()
    @GetMapping("/unit") fun unit() {}
    @GetMapping("/as-list") fun asList(): List<Int> = intArrayOf(1, 2).asList()
    @GetMapping("/with-default") fun withDefault(): Map<String, Int> = mapOf("a" to 1).withDefault { 0 }
    @GetMapping("/more-ranges") fun moreRanges() = MoreRangesBox(1L..2L, 'a'..'b', 1.0..2.0)
    @GetMapping("/instant") fun instant() = InstantBox(kotlin.time.Instant.fromEpochSeconds(1))

    @PostMapping("/duration") fun echoDuration(@RequestBody body: DurationBox) = body
    @PostMapping("/uint") fun echoUInt(@RequestBody body: UIntBox) = body
    @PostMapping("/range") fun echoRange(@RequestBody body: RangeBox) = body
    @PostMapping("/pairs") fun echoPairs(@RequestBody body: PairListBox) = body
    @PostMapping("/pair") fun echoPair(@RequestBody body: Pair<String, Int>) = body
    @PostMapping("/sku") fun echoSku(@RequestBody body: SkuBox) = body
    @PostMapping("/uuid") fun echoUuid(@RequestBody body: UuidBox) = body
}
