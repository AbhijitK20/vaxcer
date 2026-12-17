package org.vaxcer.data

/** Replaces each |name| in [sql] with the quoted identifier for this dialect. */
internal fun Dialect.quoted(sql: String): String = Regex("\\|([^|]+)\\|").replace(sql) { match ->
    val name = match.groupValues[1]
    when (this) {
        Dialect.POSTGRESQL -> "\"$name\""
        Dialect.MYSQL, Dialect.MARIADB, Dialect.H2 -> "`$name`"
        Dialect.SQLSERVER -> "[$name]"
        Dialect.ORACLE -> "\"${name.uppercase()}\""
    }
}

/** The clause that limits a page for this dialect. */
internal val Dialect.pageSql: String
    get() = when (this) {
        Dialect.POSTGRESQL, Dialect.MYSQL, Dialect.MARIADB -> "LIMIT :limit OFFSET :offset"
        Dialect.H2, Dialect.SQLSERVER, Dialect.ORACLE -> "OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY"
    }
