package org.vaxcer.data.kafka.projection

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.Dialect
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

class SqlKafkaProjectionTest {
    @Test
    fun `when the dialect has no supported checkpoint upsert then construction fails`() {
        val supported = setOf(Dialect.POSTGRESQL, Dialect.MYSQL, Dialect.MARIADB)
        for (dialect in Dialect.entries) {
            val client = mockk<DatabaseClient> { every { this@mockk.dialect } returns dialect }
            val create = { SqlKafkaProjection("orders", "orders", client) { _, _ -> } }
            if (dialect in supported) create() else assertFailsWith<IllegalArgumentException> { create() }
        }
    }
}
