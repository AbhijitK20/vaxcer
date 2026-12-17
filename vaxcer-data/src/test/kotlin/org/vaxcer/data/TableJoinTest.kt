package org.vaxcer.data

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TableJoinTest {
    private data class Book(val id: Long, val title: String?, val data: SqlJson?)
    private data class Review(val id: Long, val bookId: Long?, val title: String?)

    private fun books(dialect: Dialect) =
        TableMapping(dialect, "books", Book::class, Book::id, mapOf(Book::title to "display name"))

    private fun reviews(dialect: Dialect) =
        TableMapping(dialect, "reviews", Review::class, Review::id, mapOf(Review::bookId to "owner"))

    @Test
    fun `when a left join has filters and paging then each input is filtered and both keys order the page`() {
        for (dialect in Dialect.entries) {
            val join = TableJoin(books(dialect), reviews(dialect), Book::id, Review::bookId, null).apply {
                filterLeft { like(Book::title, "A%") }
                filterRight { where(Review::title, "ok") }
                orderByRight(Review::id, SortOrder.DESC)
                limit(3, 2)
            }
            val expected = "SELECT l.|id| AS l_0, l.|display name| AS l_1, l.|data| AS l_2, " +
                "CASE WHEN r.|owner| IS NULL THEN 0 ELSE 1 END AS right_present, " +
                "r.|id| AS r_0, r.|owner| AS r_1, r.|title| AS r_2 " +
                "FROM (SELECT |id|, |display name|, |data| FROM |books| WHERE |display name| LIKE :lf0) l " +
                "LEFT JOIN (SELECT |id|, |owner|, |title| FROM |reviews| WHERE |title| = :rf0) r " +
                "ON l.|id| = r.|owner| ORDER BY r.|id| DESC, l.|id| ASC ${dialect.pageSql}"
            assertEquals(dialect.quoted(expected), join.sql(outer = true))
            assertEquals(mapOf("id" to "l_0", "title" to "l_1", "data" to "l_2"), join.left.labels)
            assertEquals(mapOf("id" to "r_0", "bookid" to "r_1", "title" to "r_2"), join.right.labels)
        }
    }

    @Test
    fun `when a table joins itself then each side uses a distinct alias`() {
        val table = reviews(Dialect.MYSQL)
        val join = TableJoin(table, table, Review::bookId, Review::id, null)
        assertEquals(
            "SELECT ${join.left.sql}, ${join.right.sql} FROM `reviews` l INNER JOIN `reviews` r ON l.`owner` = r.`id`",
            join.sql(outer = false),
        )
    }

    @Test
    fun `when join keys have different scalar types then the join is rejected`() {
        val table = books(Dialect.POSTGRESQL)
        assertFailsWith<IllegalArgumentException> { TableJoin(table, table, Book::id, Book::title, null) }
        assertFailsWith<IllegalArgumentException> { TableJoin(table, table, Book::data, Book::data, null) }
    }

    @Test
    fun `when grouped counts have a threshold then row filtering precedes grouping and count filtering follows it`() {
        for (dialect in listOf(Dialect.POSTGRESQL, Dialect.SQLSERVER)) {
            val table = books(dialect)
            val where = TableWhere(table, null).apply { where(Book::id, Comparison.GT, 5L) }
            val count = if (dialect == Dialect.SQLSERVER) "COUNT_BIG(*)" else "COUNT(*)"
            val sql = dialect.quoted("SELECT |display name| AS group_value, $count AS group_count FROM |books| WHERE |id| > :f0 GROUP BY |display name|")
            assertEquals(sql, where.groupCountSql(table.column(Book::title), 1))
            assertEquals("$sql HAVING $count >= :minimumCount", where.groupCountSql(table.column(Book::title), 2))
            assertFailsWith<IllegalArgumentException> { where.groupCountSql(table.column(Book::title), 0) }
            assertFailsWith<IllegalArgumentException> { where.groupCountSql(table.column(Book::data), 1) }
        }
    }
}
