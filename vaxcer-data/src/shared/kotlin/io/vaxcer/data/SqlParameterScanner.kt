package io.vaxcer.data

/** Shared by the runtime binder and KSP. Only the runtime knows the application's SQL dialect. */
internal class SqlParameterScanner(
    private val sql: String,
    private val postgres: Boolean,
    private val selectMethod: String? = null,
) {
    data class Parameter(val name: String, val start: Int, val end: Int)

    fun parse(): List<Parameter> = buildList {
        var started = false
        var ended = false
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            val next = sql.getOrNull(i + 1)
            when {
                c.isWhitespace() -> { i++; continue }
                (c == '-' && next == '-' && (postgres || isCommentSpace(sql.getOrNull(i + 2)))) ||
                    (c == '#' && !postgres) -> {
                    i += if (c == '#') 1 else 2
                    while (i < sql.length && sql[i] != '\n' && !(postgres && sql[i] == '\r')) i++
                    continue
                }
                c == '/' && next == '*' -> {
                    if (selectMethod != null && !postgres) {
                        require(!sql.startsWith("/*!", i) && !sql.startsWith("/*M!", i, ignoreCase = true)) {
                            "$selectMethod: executable SQL comments are unsupported in @Select"
                        }
                    }
                    i = blockCommentEnd(i, nested = postgres)
                    continue
                }
            }
            if (selectMethod != null) {
                if (!started) {
                    val after = sql.getOrNull(i + 6)
                    require(sql.regionMatches(i, "SELECT", 0, 6, ignoreCase = true) &&
                        (after == null || (!isIdentifierPart(after) && after != '$'))) {
                        "$selectMethod: @Select SQL must start with SELECT"
                    }
                    started = true
                }
                require(!ended) { "$selectMethod: @Select accepts one SELECT statement" }
                val positional = if (postgres) c == '$' && next != null && next in '0'..'9' else c == '?'
                require(!positional) { "$selectMethod: @Select accepts only named SQL parameters" }
                ended = c == ';'
            }
            i = when {
                c == '\'' || c == '"' -> quotedEnd(i, backslashEscapes = !postgres)
                c == '`' && !postgres -> quotedEnd(i, backslashEscapes = false)
                postgres && (c == 'E' || c == 'e') && next == '\'' -> quotedEnd(i + 1, backslashEscapes = true)
                postgres && c == '$' -> dollarQuotedEnd(i)
                postgres && isIdentifierStart(c) -> {
                    // A dollar sign or an E at the end of an identifier cannot start a string.
                    var end = i + 1
                    while (end < sql.length && (isIdentifierPart(sql[end]) || sql[end] == '$')) end++
                    end
                }
                c == ':' && next == ':' -> i + 2
                c == ':' && next != null && (next.isLetter() || next == '_') -> {
                    var end = i + 2
                    while (end < sql.length && (sql[end].isLetterOrDigit() || sql[end] == '_')) end++
                    add(Parameter(sql.substring(i + 1, end), i, end))
                    end
                }
                else -> i + 1
            }
        }
        require(selectMethod == null || started) { "$selectMethod: @Select SQL must start with SELECT" }
    }

    private fun quotedEnd(start: Int, backslashEscapes: Boolean): Int {
        val quote = sql[start]
        var i = start + 1
        while (i < sql.length) {
            when (sql[i++]) {
                quote -> if (sql.getOrNull(i) == quote) i++ else return i
                '\\' -> if (backslashEscapes && i < sql.length) i++
            }
        }
        return i
    }

    private fun dollarQuotedEnd(start: Int): Int {
        var end = start + 1
        if (end < sql.length && isIdentifierStart(sql[end])) {
            end++
            while (end < sql.length && isIdentifierPart(sql[end])) end++
        }
        if (sql.getOrNull(end) != '$') return start + 1
        val delimiter = sql.substring(start, end + 1)
        val close = sql.indexOf(delimiter, end + 1)
        return if (close < 0) sql.length else close + delimiter.length
    }

    private fun blockCommentEnd(start: Int, nested: Boolean): Int {
        var depth = 1
        var i = start + 2
        while (i < sql.length && depth > 0) {
            when {
                sql.startsWith("*/", i) -> {
                    depth--
                    i += 2
                }
                nested && sql.startsWith("/*", i) -> {
                    depth++
                    i += 2
                }
                else -> i++
            }
        }
        return i
    }

    private fun isIdentifierStart(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c == '_' || c.code >= 128
    private fun isIdentifierPart(c: Char): Boolean = isIdentifierStart(c) || c in '0'..'9'
    private fun isCommentSpace(c: Char?): Boolean = c == null || c <= ' ' || c == '\u007f'
}
