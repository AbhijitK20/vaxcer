package org.vaxcer.core.env

/** Index the members of each declared configuration group. Free-form prefixes have no members. */
internal class ConfigurationKeys(names: Iterable<String>) {
    private class Node(val spelling: String) {
        val children = mutableMapOf<String, Node>()
        var declared = false
    }

    private val root = Node("")
    private val checkedLists = mutableSetOf<Pair<String, String>>()

    init {
        for (name in names) {
            var node = root
            for (segment in name.replace("[]", ".[]").split('.')) {
                node = node.children.getOrPut(PropertyKeys.canonical(segment)) { Node(segment) }
            }
            node.declared = true
        }
    }

    /** No values or placeholder expansions are needed to check a property name. */
    fun warning(key: String, source: String): String? {
        // A flattened scalar array supplies one key per element. Check its declared name once per source.
        val path = if (key.endsWith(']')) key.replace(TRAILING_INDICES, "") else key
        if (path != key && !checkedLists.add(source to path)) return null
        val segments = PropertyKeys.segments(path)
        var node = root
        var correction: String? = null
        for ((index, segment) in segments.withIndex()) {
            // Scalar collections and string maps have no declared child fields.
            if (node.children.isEmpty()) return null
            val part = when (segment) {
                is PropertyKeys.Segment.Name -> segment.canonical
                is PropertyKeys.Segment.Index -> "[]"
            }
            val child = node.children[part] ?: node.children["*"]
            if (child != null) {
                node = child
                continue
            }
            // Only correct one segment. The rest of the path must lead to a declared property.
            if (node === root || correction != null) return null
            val last = index == segments.lastIndex
            if (last && node.children.values.none { it.declared }) return null
            val message = "Unknown property '$path' in $source."
            val fallback = if (last) message else null
            if (segment !is PropertyKeys.Segment.Name) return fallback
            node = closest(part, node.children) ?: return fallback
            val suggestion = path.replaceRange(segment.start, segment.start + segment.original.length, node.spelling)
            correction = "$message Did you mean '$suggestion'?"
            if (last) return correction
        }
        return correction.takeIf { node.declared }
    }

    /** Only suggest a unique, close match in the same group. */
    private fun closest(part: String, siblings: Map<String, Node>): Node? {
        if (part.length !in 2..128) return null
        var limit = if (part.length < 5) 1 else 2
        var match: Node? = null
        var tied = false
        for ((name, sibling) in siblings) {
            if (kotlin.math.abs(name.length - part.length) > limit) continue
            val distance = editDistance(name, part)
            if (distance <= limit) {
                tied = match != null && distance == limit
                match = sibling
                limit = distance
            }
        }
        return if (tied) null else match
    }

    private fun editDistance(first: String, second: String): Int {
        val row = IntArray(second.length + 1) { it }
        for ((i, left) in first.withIndex()) {
            var diagonal = row[0]
            row[0] = i + 1
            for ((j, right) in second.withIndex()) {
                val above = row[j + 1]
                row[j + 1] = if (left == right) diagonal else minOf(diagonal, above, row[j]) + 1
                diagonal = above
            }
        }
        return row.last()
    }

    private companion object {
        val TRAILING_INDICES = Regex("""(?:\[\d+])+$""")
    }
}
