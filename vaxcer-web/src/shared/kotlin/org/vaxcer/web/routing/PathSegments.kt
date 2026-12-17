package org.vaxcer.web.routing

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Decodes percent-encoded path segments.
 *
 * A plus sign stays literal. Decoding each segment after splitting the path
 * preserves an encoded slash (`%2F`) inside a segment.
 */
internal fun decodePathSegment(segment: String, invalid: (String) -> IllegalArgumentException): String {
    if ('%' !in segment) return segment
    val out = ByteArrayOutputStream(segment.length)
    var i = 0
    while (i < segment.length) {
        val c = segment[i]
        if (c == '%') {
            if (i + 2 >= segment.length) throw invalid("Invalid percent encoding in path segment '$segment'")
            val hi = Character.digit(segment[i + 1], 16)
            val lo = Character.digit(segment[i + 2], 16)
            if (hi < 0 || lo < 0) throw invalid("Invalid percent encoding in path segment '$segment'")
            out.write((hi shl 4) or lo)
            i += 3
        } else {
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
    }
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(out.toByteArray())).toString()
    } catch (e: CharacterCodingException) {
        throw invalid("Invalid UTF-8 in path segment '$segment'")
    }
}
