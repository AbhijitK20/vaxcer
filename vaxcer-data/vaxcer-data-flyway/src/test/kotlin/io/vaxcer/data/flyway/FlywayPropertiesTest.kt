package io.vaxcer.data.flyway

import io.r2dbc.spi.ConnectionFactoryOptions
import io.vaxcer.data.DatabaseProperties
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    private fun derive(url: String) = FlywayProperties().resolveJdbcUrl(url, DatabaseProperties(url).connectionOptions())

    @Test
    fun `SQL Server and Oracle URLs use the target syntax of their JDBC drivers`() {
        assertEquals("jdbc:sqlserver://db:1433;databaseName={app;a}}b}", derive("r2dbc:sqlserver://user:secret@db:1433/app;a%7Db"))
        assertEquals("jdbc:sqlserver://db", derive("r2dbc:mssql://db"))
        assertEquals("jdbc:oracle:thin:@//db:1521/FREEPDB1", derive("r2dbc:oracle://user:secret@db:1521/FREEPDB1"))
    }

    @Test
    fun `H2 URLs keep engine settings and an in-memory database must outlive the migration`() {
        assertEquals("jdbc:h2:mem:app;DB_CLOSE_DELAY=-1;MODE=Oracle", derive("r2dbc:h2:mem:///app?options=DB_CLOSE_DELAY=-1;MODE=Oracle"))
        assertEquals("jdbc:h2:file:./data/app", derive("r2dbc:h2:file:///./data/app"))
        val failure = assertFailsWith<IllegalArgumentException> { derive("r2dbc:h2:mem:///app") }
        assertTrue("DB_CLOSE_DELAY" in failure.message.orEmpty())
    }

    @Test
    fun `driver options and secure schemes require a JDBC override`() {
        val explicit = "jdbc:postgresql://db/app?sslmode=verify-full"
        for (url in listOf("r2dbcs:postgresql://db/app", "r2dbc:postgresql://user:secret@db/app?schema=orders",
            "r2dbc:postgresql:failover://db1,db2/app", "jdbc:postgresql://db/app?sslmode=require",
            "r2dbc:sqlserver://db/app?ssl=true", "r2dbcs:oracle://db/app", "r2dbc:h2:file:///./app?MODE=Oracle", null)) {
            val options = url?.let { DatabaseProperties(it).connectionOptions() }
            val failure = assertFailsWith<IllegalArgumentException> { FlywayProperties().resolveJdbcUrl(url, options) }
            assertFalse("secret" in failure.message.orEmpty())
            assertEquals(explicit, FlywayProperties(jdbcUrl = explicit).resolveJdbcUrl(url, options))
        }
        assertFailsWith<IllegalArgumentException> { FlywayProperties(jdbcUrl = "r2dbc:mysql://db/app").resolveJdbcUrl(null, null) }
    }
}
