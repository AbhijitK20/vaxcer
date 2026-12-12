package io.vaxcer.data

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryMetadata
import io.r2dbc.spi.ConnectionFactoryOptions
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import reactor.core.publisher.Mono
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DatabaseTest {
    @BeforeEach
    fun installDriver() {
        val factory = mockk<ConnectionFactory> {
            every { create() } returns Mono.never()
            every { metadata } returns ConnectionFactoryMetadata { "test" }
        }
        mockkStatic(ConnectionFactories::class)
        every { ConnectionFactories.find(any<ConnectionFactoryOptions>()) } returns factory
    }

    @AfterEach
    fun removeDriver() = unmockkStatic(ConnectionFactories::class)

    private fun database(url: String) = Database(DatabaseProperties(url, pool = PoolProperties(initialSize = 0, maxSize = 1)))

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
