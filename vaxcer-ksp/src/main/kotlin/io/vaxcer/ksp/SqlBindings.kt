package io.vaxcer.ksp

import io.vaxcer.data.SqlParameterScanner

/** Report only mismatches that hold under both PostgreSQL and MySQL/MariaDB lexical rules. */
internal fun sqlBindingErrors(sql: String, arguments: Set<String>): List<String> {
    fun names(postgres: Boolean) = SqlParameterScanner(sql, postgres).parse().mapTo(linkedSetOf()) { it.name }
    val postgres = names(true)
    val mysql = names(false)
    val missing = postgres.intersect(mysql) - arguments
    val unused = arguments - postgres - mysql
    return buildList {
        if (missing.isNotEmpty()) add("Unbound SQL parameters: ${missing.joinToString { ":$it" }}")
        if (unused.isNotEmpty()) add("Method arguments without matching SQL parameters: ${unused.joinToString()}")
    }
}
