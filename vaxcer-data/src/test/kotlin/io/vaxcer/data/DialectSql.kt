package io.vaxcer.data

/** Replaces each |name| in [sql] with the quoted identifier for this dialect. */
internal fun Dialect.quoted(sql: String): String = Regex("\\|([^|]+)\\|").replace(sql) { match ->
    val name = match.groupValues[1]
    when (this) {
        Dialect.POSTGRESQL -> "\"$name\""
        Dialect.MYSQL, Dialect.MARIADB, Dialect.H2 -> "`$name`"
    }
}
