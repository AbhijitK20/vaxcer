package org.vaxcer.data

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class TableWhereTest {
    private data class Item(val id: Int, val name: String?, val metadata: SqlJson?)

    private fun predicates(dialect: Dialect = Dialect.POSTGRESQL) =
        TableWhere(TableMapping(dialect, "items", Item::class, Item::id, emptyMap()), null)

    private fun render(where: TableWhere<Item>, dialect: Dialect): NamedSql.Rendered {
        val bindings = mutableMapOf<String, NamedSql.Binding>()
        where.bindConditions { name, value, _ -> bindings[name] = NamedSql.Binding.Value(requireNotNull(value)) }
        return NamedSql(where.whereSql(), dialect).render(bindings)
    }

    @Test
    fun `when filter groups are nested then SQL preserves precedence and binds each value once`() {
        val where = predicates().apply {
            where(Item::id, Comparison.GE, 1)
            anyOf {
                allOf { like(Item::name, "A%"); where(Item::id, Comparison.LT, 3) }
                whereIn(Item::name, listOf("B", null))
            }
            not { where(Item::id, 2) }
        }
        val rendered = render(where, Dialect.POSTGRESQL)
        assertEquals(
            """ WHERE "id" >= $1 AND (("name" LIKE $2 AND "id" < $3) OR ("name" IN ($4) OR "name" IS NULL)) AND NOT ("id" = $5)""",
            rendered.sql,
        )
        assertEquals(listOf(1, "A%", 3, "B", 2), rendered.arguments.map { (it as NamedSql.Binding.Value).value })
    }

    @Test
    fun `when filter operands are invalid then empty membership is false and malformed groups fail`() {
        val where = predicates()
        where.whereIn(Item::id, emptyList())
        assertEquals(" WHERE 1 = 0", where.whereSql())
        assertFailsWith<IllegalArgumentException> { where.anyOf {} }
        assertFailsWith<IllegalArgumentException> { where.where(Item::name, Comparison.GT, null) }
        assertFailsWith<IllegalArgumentException> { where.where(Item::id, "2") }
        assertFailsWith<IllegalArgumentException> { where.where(Item::metadata, SqlJson("null")) }
        assertFailsWith<IllegalArgumentException> { where.whereJsonText(Item::name, listOf("a"), "") }
        assertFailsWith<IllegalArgumentException> { where.whereJsonText(Item::metadata, emptyList(), "") }
        assertEquals(" WHERE 1 = 0", where.whereSql())
    }

    @Test
    fun `when JSON keys contain path syntax then each key remains a single path component`() {
        for (dialect in listOf(Dialect.POSTGRESQL, Dialect.MYSQL, Dialect.MARIADB)) {
            val keys = listOf("a.b", "x[\"y\"]")
            val where = predicates(dialect).apply { whereJsonText(Item::metadata, keys, "null") }
            val sql = render(where, dialect)
            keys.forEach { assertFalse(it in sql.sql) }
            val values = sql.arguments.map { (it as NamedSql.Binding.Value).value }
            assertEquals(if (dialect == Dialect.POSTGRESQL) keys + "null" else keys + keys + "null", values)
        }
        for (dialect in listOf(Dialect.H2, Dialect.SQLSERVER, Dialect.ORACLE)) {
            assertFailsWith<IllegalArgumentException> { predicates(dialect).whereJsonText(Item::metadata, listOf("a"), "x") }
        }
    }

    @Test
    fun `when JSON and SQL null are bound then each uses its own driver representation`() {
        for (dialect in Dialect.entries) {
            val sql = NamedSql("VALUES (:doc, :absent)", dialect).render(mapOf(
                "doc" to NamedSql.Binding.Value(SqlJson("null")),
                "absent" to NamedSql.Binding.Null(SqlJson::class.java),
            ))
            val expected = when (dialect) {
                Dialect.POSTGRESQL -> "VALUES (CAST($1 AS json), CAST($2 AS json))"
                Dialect.H2 -> "VALUES (? FORMAT JSON, ? FORMAT JSON)"
                Dialect.SQLSERVER -> "VALUES (@p0, @p1)"
                else -> "VALUES (?, ?)"
            }
            assertEquals(expected, sql.sql)
            assertEquals("null", (sql.arguments[0] as NamedSql.Binding.Value).value)
            assertEquals(String::class.java, (sql.arguments[1] as NamedSql.Binding.Null).type)
        }
    }
}
