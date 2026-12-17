package org.vaxcer.core.env

/** Naming rules for configuration keys. */
internal object PropertyKeys {
    /** Maps `vaxcer.server.max-content-length` and `VAXCER.SERVER.MAX_CONTENT_LENGTH` to the same canonical key. */
    fun canonical(key: String): String {
        val out = StringBuilder(key.length)
        for (c in key) {
            if (c == '-' || c == '_') continue
            out.append(c.lowercaseChar())
        }
        return out.toString()
    }

    /** Converts `APP_SERVERS_0_HOST` to `app.servers[0].host`. Returns null for invalid names. */
    fun fromEnvironmentVariable(name: String): String? {
        if (name.isEmpty() || !name.all { it.isLetterOrDigit() || it == '_' }) return null
        val out = StringBuilder()
        for (part in name.lowercase().split('_')) {
            if (part.isEmpty()) continue
            if (part.all { it.isDigit() } && out.isNotEmpty()) {
                out.append('[').append(part).append(']')
            } else {
                if (out.isNotEmpty()) out.append('.')
                out.append(part)
            }
        }
        return out.toString().ifEmpty { null }
    }

    sealed interface Segment {
        data class Name(val original: String, val start: Int) : Segment {
            val canonical: String = canonical(original)
        }
        data class Index(val index: Int) : Segment
    }

    /** `a.b[0].c` -> [Name(a), Name(b), Index(0), Name(c)]. */
    fun segments(key: String): List<Segment> {
        val result = ArrayList<Segment>()
        val name = StringBuilder()
        var i = 0
        fun flush() {
            if (name.isNotEmpty()) result += Segment.Name(name.toString(), i - name.length)
            name.clear()
        }
        while (i < key.length) {
            when (val c = key[i]) {
                '.' -> flush()
                '[' -> {
                    flush()
                    val end = key.indexOf(']', i)
                    val inside = if (end > i) key.substring(i + 1, end) else ""
                    val index = inside.toIntOrNull()
                    if (index != null && index >= 0) {
                        result += Segment.Index(index)
                    } else {
                        result += Segment.Name(inside, i + 1) // A map key written as [some.key].
                    }
                    i = if (end > i) end else key.length
                }
                else -> name.append(c)
            }
            i++
        }
        flush()
        return result
    }

    /** Returns canonical list roots for a key. For `a.b[0].c[1]`, these are `a.b` and `a.b[0].c`. */
    fun listRoots(key: String): List<String> {
        if ('[' !in key) return emptyList()
        return BRACKETS.findAll(key)
            .filter { (it.groupValues[1].toIntOrNull() ?: -1) >= 0 }
            .map { canonical(key.substring(0, it.range.first).removeSuffix(".")) }
            .toList()
    }

    private val BRACKETS = Regex("""\[([^]]*)]""")
}
