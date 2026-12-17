package org.vaxcer.ksp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SqlBindingsTest {
    @Test
    fun `missing and unused names are reported together and repeated names count once`() {
        val sql = "SELECT :id, :id, :name WHERE active = :active"
        assertEquals(
            listOf("Unbound SQL parameters: :id, :name", "Method arguments without matching SQL parameters: accountId"),
            sqlBindingErrors(sql, setOf("active", "accountId")),
        )
    }

    @Test
    fun `string literals quoted identifiers casts and comments do not add bindings`() {
        val sql = """
            SELECT ':value', 'it''s :escaped', ":column", :id::int, :id
            /* :block */ -- :line
            WHERE tenant = :tenant
        """.trimIndent()
        assertTrue(sqlBindingErrors(sql, setOf("id", "tenant")).isEmpty())
    }

    @Test
    fun `only certain errors are reported when the database is unknown`() {
        val sql = "SELECT :required, $$:postgresLiteral$$, `:mysqlIdentifier`"
        for (arguments in listOf(emptySet(), setOf("postgresLiteral", "mysqlIdentifier"))) {
            assertEquals(listOf("Unbound SQL parameters: :required"), sqlBindingErrors(sql, arguments))
        }
    }

    @Test
    fun `when one dialect ignores a name then only common unbound parameters are reported`() {
        for (sql in listOf(
            "SELECT :required // :h2",
            "SELECT :required AS [column:sqlServer]",
            "SELECT :required, q'[it's :oracle]' FROM dual",
        )) {
            assertEquals(listOf("Unbound SQL parameters: :required"), sqlBindingErrors(sql, emptySet()))
        }
    }

    @Test
    fun `when only one dialect uses an argument then it is not reported as unused`() {
        val sql = "SELECT [owner's name] FROM accounts WHERE id = :id"
        assertEquals(
            listOf("Method arguments without matching SQL parameters: extra"),
            sqlBindingErrors(sql, setOf("id", "extra")),
        )
    }
}
