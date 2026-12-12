package io.vaxcer.data.flyway

import io.r2dbc.spi.ConnectionFactoryOptions
import io.vaxcer.data.DatabaseProperties
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class FlywayPropertiesTest {
    @Test
    fun `plain URLs preserve network targets and resolve credentials separately`() {
        for (driver in listOf("postgresql", "mysql", "mariadb")) {
            val url = "r2dbc:$driver://first:p%40ss@[::1]:5432/my%20db"
            val options = DatabaseProperties(url, username = "configured").connectionOptions()
            val path = if (driver == "mariadb") "my db" else "my%20db"
            assertEquals("jdbc:$driver://[::1]:5432/$path", FlywayProperties().resolveJdbcUrl(url, options))
            assertEquals("configured", options.getValue(ConnectionFactoryOptions.USER))
            assertEquals("p@ss", options.getValue(ConnectionFactoryOptions.PASSWORD).toString())
        }
    }

    @Test
    fun `database names survive the JDBC driver path decoding rules`() {
        for (driver in listOf("postgresql", "mysql", "mariadb")) {
            val url = "r2dbc:$driver://db/orders+archive%20v2"
            val path = if (driver == "mariadb") "orders+archive v2" else "orders%2Barchive%20v2"
            assertEquals("jdbc:$driver://db/$path", FlywayProperties().resolveJdbcUrl(url, DatabaseProperties(url).connectionOptions()))
        }
        val url = "r2dbc:mariadb://db/orders%3Farchive"
        assertFailsWith<IllegalArgumentException> { FlywayProperties().resolveJdbcUrl(url, DatabaseProperties(url).connectionOptions()) }
    }

    @Test
    fun `a PostgreSQL URL without a database still targets the datasource user's database`() {
        val url = "r2dbc:postgresql://db:5432"
        val options = DatabaseProperties(url, username = "app+role").connectionOptions()
        assertEquals("jdbc:postgresql://db:5432/app%2Brole", FlywayProperties(username = "migrator").resolveJdbcUrl(url, options))
    }

    @Test
    fun `driver options and secure schemes require a JDBC override`() {
        val explicit = "jdbc:postgresql://db/app?sslmode=verify-full"
        for (url in listOf("r2dbcs:postgresql://db/app", "r2dbc:postgresql://user:secret@db/app?schema=orders",
            "r2dbc:postgresql:failover://db1,db2/app", "jdbc:postgresql://db/app?sslmode=require", null)) {
            val options = url?.let { DatabaseProperties(it).connectionOptions() }
            val failure = assertFailsWith<IllegalArgumentException> { FlywayProperties().resolveJdbcUrl(url, options) }
            assertFalse("secret" in failure.message.orEmpty())
            assertEquals(explicit, FlywayProperties(jdbcUrl = explicit).resolveJdbcUrl(url, options))
        }
        assertFailsWith<IllegalArgumentException> { FlywayProperties(jdbcUrl = "r2dbc:mysql://db/app").resolveJdbcUrl(null, null) }
    }
}
