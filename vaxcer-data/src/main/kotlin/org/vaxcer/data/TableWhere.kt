package org.vaxcer.data

import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

public enum class Comparison(internal val sql: String) {
    EQ("="), NE("<>"), LT("<"), LE("<="), GT(">"), GE(">="),
}

@DslMarker
public annotation class TableDsl

/** Conditions for mapped queries. Sibling conditions use AND unless they are inside [anyOf]. */
@TableDsl
public open class TableWhere<T : Any> internal constructor(
    internal val mapping: TableMapping<T>,
    private val database: Database?,
    private val prefix: String = "f",
) {
    private data class Argument(val name: String, val value: Any, val type: KClass<*>)

    private val terms = mutableListOf<String>()
    private val arguments = mutableListOf<Argument>()

    public fun <V> where(property: KProperty1<T, V>, value: V) {
        where(property, Comparison.EQ, value)
    }

    public fun <V> where(property: KProperty1<T, V>, comparison: Comparison, value: V) {
        val column = mapping.column(property)
        column.checkValue(value)
        terms += if (value == null) {
            when (comparison) {
                Comparison.EQ -> "${column.sql} IS NULL"
                Comparison.NE -> "${column.sql} IS NOT NULL"
                else -> throw IllegalArgumentException("Only EQ and NE support a null operand")
            }
        } else {
            requireScalar(column)
            "${column.sql} ${comparison.sql} ${argument(value, column.type)}"
        }
    }

    /** Matches a SQL LIKE pattern. The database applies its configured collation. */
    public fun like(property: KProperty1<T, String?>, pattern: String) {
        val column = mapping.column(property)
        requireScalar(column)
        terms += "${column.sql} LIKE ${argument(pattern, String::class)}"
    }

    /** Matches any supplied value. An empty collection matches no rows. */
    public fun <V> whereIn(property: KProperty1<T, V>, values: Collection<V>) {
        val column = mapping.column(property)
        requireScalar(column)
        values.forEach(column::checkValue)
        val items = values.filterNotNull()
        val parts = buildList {
            if (items.isNotEmpty()) {
                val markers = items.joinToString { argument(it, column.type) }
                add("${column.sql} IN ($markers)")
            }
            if (items.size != values.size) add("${column.sql} IS NULL")
        }
        terms += when (parts.size) {
            0 -> "1 = 0"
            1 -> parts.single()
            else -> parts.joinToString(" OR ", "(", ")")
        }
    }

    /** Matches a column against a single-column subquery on the same database. */
    public fun <U : Any, V> whereIn(
        property: KProperty1<T, V>,
        table: EntityTable<U, *>,
        select: KProperty1<U, V>,
        filter: TableWhere<U>.() -> Unit = {},
    ) {
        require(database === table.client.database) { "A subquery must use the same database" }
        val outer = mapping.column(property)
        val inner = table.mapping.column(select)
        outer.requireComparableTo(inner)
        val child = TableWhere(table.mapping, database, childPrefix()).apply(filter)
        terms += "${outer.sql} IN (SELECT ${inner.sql} FROM ${table.mapping.tableSql}${child.whereSql()})"
        arguments.addAll(child.arguments)
    }

    public fun allOf(block: TableWhere<T>.() -> Unit) { group(" AND ", "", block) }

    public fun anyOf(block: TableWhere<T>.() -> Unit) { group(" OR ", "", block) }

    public fun not(block: TableWhere<T>.() -> Unit) { group(" AND ", "NOT ", block) }

    /**
     * Matches a JSON string at an object-key path. Each path segment and the value are bound parameters.
     * Requires PostgreSQL, MySQL, or MariaDB.
     */
    public fun whereJsonText(property: KProperty1<T, *>, path: List<String>, value: String) {
        val column = mapping.column(property)
        require(column.storageType == SqlJson::class) { "A JSON path requires a JSON column" }
        require(path.isNotEmpty()) { "A JSON path requires at least one key" }
        val keys = path.map { argument(it, String::class) }
        val expected = argument(value, String::class)
        terms += when (mapping.dialect) {
            Dialect.POSTGRESQL -> {
                val node = keys.fold("CAST(${column.sql} AS json)") { parent, key -> "($parent -> CAST($key AS text))" }
                "(json_typeof($node) = 'string' AND ($node #>> '{}') = $expected)"
            }
            Dialect.MYSQL, Dialect.MARIADB -> {
                val keyPath = keys.joinToString(", '.', ") { "JSON_QUOTE($it)" }
                val node = "JSON_EXTRACT(${column.sql}, CONCAT('$.', $keyPath))"
                "(JSON_TYPE($node) = 'STRING' AND JSON_UNQUOTE($node) = $expected)"
            }
            else -> throw IllegalArgumentException("whereJsonText is unsupported on ${mapping.dialect}. Use explicit SQL")
        }
    }

    private fun group(join: String, operator: String, block: TableWhere<T>.() -> Unit) {
        val child = TableWhere(mapping, database, childPrefix()).apply(block)
        require(child.terms.isNotEmpty()) { "A condition group must contain at least one condition" }
        terms += child.terms.joinToString(join, "$operator(", ")")
        arguments.addAll(child.arguments)
    }

    private fun childPrefix(): String = "${prefix}g${terms.size}_"

    private fun argument(value: Any, type: KClass<*>): String {
        val name = "$prefix${arguments.size}"
        arguments += Argument(name, value, type)
        return ":$name"
    }

    private fun requireScalar(column: TableMapping.Column<*>) {
        require(column.storageType != SqlJson::class) { "Use whereJsonText or explicit SQL for JSON comparisons" }
    }

    internal fun whereSql(): String = if (terms.isEmpty()) "" else terms.joinToString(" AND ", prefix = " WHERE ")

    internal fun bindConditions(bind: (String, Any?, KClass<*>) -> Unit) {
        arguments.forEach { bind(it.name, it.value, it.type) }
    }
}
