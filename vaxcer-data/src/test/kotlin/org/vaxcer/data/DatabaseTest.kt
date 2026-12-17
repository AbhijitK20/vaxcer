package org.vaxcer.data

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryMetadata
import io.r2dbc.spi.ConnectionFactoryOptions
import io.r2dbc.spi.TransactionDefinition
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.reactivestreams.Publisher
import reactor.core.publisher.Mono
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DatabaseTest {
    private val events = mutableListOf<String>()
    private fun event(name: String): Publisher<Void> = Mono.fromRunnable { events += name }

    private val connection = mockk<Connection> {
        every { validate(any()) } returns Mono.just(true)
        every { close() } returns Mono.empty()
        every { beginTransaction(any<TransactionDefinition>()) } answers { event("begin") }
        every { rollbackTransaction() } answers { event("rollback") }
        every { setAutoCommit(true) } answers { event("auto-commit") }
    }

    @BeforeEach
    fun installDriver() {
        val factory = mockk<ConnectionFactory> {
            every { create() } returns Mono.just(connection)
            every { metadata } returns ConnectionFactoryMetadata { "test" }
        }
        mockkStatic(ConnectionFactories::class)
        every { ConnectionFactories.find(any<ConnectionFactoryOptions>()) } returns factory
    }

    @AfterEach
    fun removeDriver() = unmockkStatic(ConnectionFactories::class)

    private fun database(url: String) = Database(DatabaseProperties(url, pool = PoolProperties(initialSize = 0, maxSize = 1)))

    @Test
    fun `when Oracle reuses a connection then auto-commit returns only after an abandoned transaction rolls back`() = runBlocking {
        for (url in listOf("r2dbc:oracle://db/app", "r2dbc:postgresql://db/app")) {
            events.clear()
            database(url).use { database ->
                val client = DatabaseClient(database)
                client.withConnection { Mono.from(it.beginTransaction(mockk<TransactionDefinition>())).block() }
                client.withConnection { }
            }
            val expected = if ("oracle" in url) listOf("auto-commit", "begin", "rollback", "auto-commit") else listOf("begin", "rollback")
            assertEquals(expected, events)
        }
    }

    @Test
    fun `when a URL carries H2 settings then the display URL keeps the protocol and omits credentials`() {
        database("r2dbc:h2:mem:///app;PASSWORD=secret").use { assertEquals("r2dbc:h2:mem:///app", it.displayUrl) }
        database("r2dbc:postgresql://user:secret@db:5432/app").use { assertEquals("r2dbc:postgresql://db:5432/app", it.displayUrl) }
    }

    @Test
    fun `when a driver has an alias then it selects the same dialect`() {
        assertEquals(Dialect.SQLSERVER, Dialect.fromDriver("mssql"))
        assertEquals(Dialect.SQLSERVER, Dialect.fromDriver("sqlserver"))
        assertFailsWith<IllegalArgumentException> { Dialect.fromDriver("sqlite") }
    }
}
