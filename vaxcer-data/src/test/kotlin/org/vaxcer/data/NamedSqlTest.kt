package org.vaxcer.data

import org.vaxcer.data.NamedSql.Binding
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NamedSqlTest {
    private fun render(sql: String, dialect: Dialect, vararg values: Pair<String, Any>) =
        NamedSql(sql, dialect).render(values.associate { (k, v) -> k to Binding.Value(v) })

    @Test
    fun `repository selects allow one query with quoted semicolons and surrounding comments`() {
        for (dialect in Dialect.entries) {
            NamedSql("/* first ; */ -- more ;\n SeLeCt ';' AS value, :id; /* done */", dialect, "Roles.list")
                .requireBindings(setOf("id"))
            val marker = when (dialect) {
                Dialect.POSTGRESQL -> "$1"
                Dialect.SQLSERVER -> "@P0"
                else -> "?"
            }
            val positional = assertFailsWith<IllegalArgumentException> { NamedSql("SELECT $marker", dialect, "Roles.list") }
            assertTrue("Roles.list" in positional.message.orEmpty())
            NamedSql("SELECT '$marker'", dialect, "Roles.list").requireBindings(emptySet())
            for (sql in listOf("/* empty */", "DELETE FROM roles", "WITH r AS (SELECT 1) SELECT * FROM r",
                "SELECTED", "SELECT 1; /* done */ DELETE FROM roles", "SELECT 1; ;")) {
                val failure = assertFailsWith<IllegalArgumentException> { NamedSql(sql, dialect, "Roles.list") }
                assertTrue("Roles.list" in failure.message.orEmpty())
                NamedSql(sql, dialect)
            }
        }
        NamedSql("SELECT $$;:ignored$$; -- trailing", Dialect.POSTGRESQL, "Roles.list").requireBindings(emptySet())
        for (comment in listOf("/*! special */", "/*M! special */")) {
            assertFailsWith<IllegalArgumentException> { NamedSql("$comment SELECT 1", Dialect.MARIADB, "Roles.list") }
        }
    }

    @Test
    fun `when the SQL dialect changes then placeholders use its parameter syntax`() {
        val sql = "select * from t where a = :a and b = :b"
        assertEquals("select * from t where a = \$1 and b = \$2", render(sql, Dialect.POSTGRESQL, "a" to 1, "b" to 2).sql)
        assertEquals("select * from t where a = ? and b = ?", render(sql, Dialect.MYSQL, "a" to 1, "b" to 2).sql)
    }

    @Test
    fun `when a parameter repeats then PostgreSQL reuses its index and MariaDB repeats its value`() {
        val sql = "select :x, :x"
        val pg = render(sql, Dialect.POSTGRESQL, "x" to 7)
        assertEquals("select \$1, \$1", pg.sql)
        assertEquals(1, pg.arguments.size)
        val my = render(sql, Dialect.MARIADB, "x" to 7)
        assertEquals("select ?, ?", my.sql)
        assertEquals(2, my.arguments.size)
    }

    @Test
    fun `when a binding contains a collection then its elements become separate ordered arguments`() {
        val r = render("select * from t where id in (:ids) and s = :s", Dialect.POSTGRESQL, "ids" to listOf(1, 2, 3), "s" to "x")
        assertEquals("select * from t where id in (\$1, \$2, \$3) and s = \$4", r.sql)
        assertEquals(listOf(1, 2, 3, "x"), r.arguments.map { (it as Binding.Value).value })
    }

    @Test
    fun `when an array is bound as a column value then the driver receives one argument`() {
        val tags = arrayOf("first", "second")
        val binding = Binding.Value(tags, expandCollections = false)
        val result = NamedSql("INSERT INTO books (tags) VALUES (:tags)", Dialect.POSTGRESQL).render(mapOf("tags" to binding))
        assertEquals("INSERT INTO books (tags) VALUES (\$1)", result.sql)
        assertEquals(listOf(binding), result.arguments)
    }

    @Test
    fun `when PostgreSQL SQL contains casts quotes and comments then only parameter tokens are replaced`() {
        val sql = """
            select ':no', 'it''s :no', "col:no", ':path\', e'\':no', x::int,
                   /* outer /* inner */ :no */ :yes --:no
        """.trimIndent()
        assertEquals(sql.replace(":yes", "\$1"), render(sql, Dialect.POSTGRESQL, "yes" to 1).sql)
    }

    @Test
    fun `when PostgreSQL SQL uses dollar quotes then tags and identifier contents stay intact`() {
        val sql = "select \$\$:no\$\$, \$body\$\$x\$:no\$x\$\$body\$, col\$tag\$, :yes"
        assertEquals(sql.replace(":yes", "\$1"), render(sql, Dialect.POSTGRESQL, "yes" to 1).sql)
    }

    @Test
    fun `when MySQL syntax uses adjacent minus signs then subtraction and line comments remain distinct`() {
        val sql = """
            select 'it\'s :no', `col:no`, 3--:amount # :no
            from t -- :no
            where id = :id
        """.trimIndent()
        for (dialect in listOf(Dialect.MYSQL, Dialect.MARIADB)) {
            val query = render(sql, dialect, "amount" to 2, "id" to 5)
            assertEquals(sql.replace(":amount", "?").replace(":id", "?"), query.sql)
            assertEquals(listOf(2, 5), query.arguments.map { (it as Binding.Value).value })
        }
    }

    @Test
    fun `when H2 SQL uses line comments dollar quotes and backslashes then only parameter tokens are replaced`() {
        val sql = "select 'it\\', $$:no$$, `c:no`, \"c:no\", a\$b /* a /* b */ :no */, 3--:no\r + :yes // :no"
        assertEquals(sql.replace(":yes", "?"), render(sql, Dialect.H2, "yes" to 1).sql)
    }

    @Test
    fun `when SQL Server SQL uses brackets and nested comments then each parameter occurrence gets its own marker`() {
        val sql = "select [c:no]]:no], 'it\\' /* a /* b */ :no */ -- :no\n, :x, :x"
        val query = render(sql, Dialect.SQLSERVER, "x" to 7)
        assertEquals(sql.replaceFirst(":x", "@p0").replaceFirst(":x", "@p1"), query.sql)
        assertEquals(2, query.arguments.size)
        NamedSql("SELECT @@VERSION", Dialect.SQLSERVER, "Server.version").requireBindings(emptySet())
    }

    @Test
    fun `when Oracle SQL uses alternative quotes then the matching delimiter ends the string`() {
        val sql = "select q'[it's :no]', Nq'!it's :no!', q'{a}b :no}', 'it\\', \"c:no\" /* a /* b */, :yes -- :no\r:no\n from dual"
        assertEquals(sql.replace(":yes", "?"), render(sql, Dialect.ORACLE, "yes" to 1).sql)
        assertFailsWith<IllegalArgumentException> { NamedSql("SELECT :1 FROM dual", Dialect.ORACLE, "Roles.find") }
    }

    @Test
    fun `when enum values are bound then scalar and collection arguments use enum names`() {
        val query = render(
            "select :db where :db in (:allowed)",
            Dialect.POSTGRESQL,
            "db" to Dialect.MYSQL,
            "allowed" to listOf(Dialect.POSTGRESQL, Dialect.MARIADB),
        )
        assertEquals(listOf("MYSQL", "POSTGRESQL", "MARIADB"), query.arguments.map { (it as Binding.Value).value })
    }

    @Test
    fun `when bindings are missing unknown or empty then rendering rejects the query`() {
        assertFailsWith<IllegalArgumentException> { render("select :a", Dialect.MYSQL) }
        assertFailsWith<IllegalArgumentException> { render("select :a", Dialect.MYSQL, "a" to 1, "typo" to 2) }
        assertFailsWith<IllegalArgumentException> { render("select :a", Dialect.MYSQL, "a" to emptyList<Int>()) }
    }
}
