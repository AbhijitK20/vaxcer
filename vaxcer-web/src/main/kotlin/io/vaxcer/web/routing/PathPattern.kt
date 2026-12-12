package io.vaxcer.web.routing

/**
 * A route pattern such as `/users/{id}/posts`.
 *
 * Each segment is either a literal or a single `{name}` path variable.
 * A segment such as `a{b}` cannot combine a variable and literal text.
 */
public class PathPattern private constructor(
    public val raw: String,
    internal val segments: List<Segment>,
) {
    public val variableNames: List<String> get() = segments.filterIsInstance<Segment.Variable>().map { it.name }

    override fun toString(): String = raw

    internal sealed interface Segment {
        data class Literal(val value: String) : Segment
        data class Variable(val name: String) : Segment
    }

    public companion object {
        public fun parse(pattern: String): PathPattern {
            require(pattern.startsWith("/")) { "Path pattern must start with '/': '$pattern'" }
            val segments = splitPath(pattern).map { parseSegment(it, pattern) }
            val duplicated = segments.filterIsInstance<Segment.Variable>()
                .groupBy { it.name }.filterValues { it.size > 1 }.keys
            require(duplicated.isEmpty()) { "Duplicate path variable names $duplicated in '$pattern'" }
            return PathPattern(pattern, segments)
        }

        private fun parseSegment(segment: String, pattern: String): Segment =
            MappingPaths.controllerVariable(segment, pattern)?.let { Segment.Variable(it) }
                ?: Segment.Literal(PathDecoder.decode(segment))

        /** Ignores empty segments, so `/a/`, `/a`, and `//a` match the same path. */
        internal fun splitPath(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }
    }
}
