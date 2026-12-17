package org.vaxcer.ksp

import org.vaxcer.data.SqlParameterScanner
import org.vaxcer.data.SqlSyntax

/** Report only mismatches that hold for every supported database. */
internal fun sqlBindingErrors(sql: String, arguments: Set<String>): List<String> {
    val names = SqlSyntax.entries.map { syntax ->
        SqlParameterScanner(sql, syntax).parse().mapTo(linkedSetOf()) { it.name }
    }
    val missing = names.first().filter { name -> name !in arguments && names.all { name in it } }
    val unused = arguments.filter { name -> names.none { name in it } }
    return buildList {
        if (missing.isNotEmpty()) add("Unbound SQL parameters: ${missing.joinToString { ":$it" }}")
        if (unused.isNotEmpty()) add("Method arguments without matching SQL parameters: ${unused.joinToString()}")
    }
}
