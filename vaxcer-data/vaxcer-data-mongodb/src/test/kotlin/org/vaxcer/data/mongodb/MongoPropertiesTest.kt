package org.vaxcer.data.mongodb

import org.vaxcer.core.env.Environment
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MongoPropertiesTest {
    @Test
    fun `explicit pool settings override the URI and preserve omitted settings`() {
        val properties = Environment.of(
            "vaxcer.data.mongodb.connection-string" to "mongodb://localhost/auth?minPoolSize=2&maxPoolSize=12&maxConnecting=4",
            "vaxcer.data.mongodb.database" to "documents",
            "vaxcer.data.mongodb.pool.max-size" to "20",
            "vaxcer.data.mongodb.pool.max-idle-time" to "5s",
            "vaxcer.data.mongodb.pool.max-life-time" to "2m",
            "vaxcer.data.mongodb.pool.max-wait-time" to "-1ms",
        ).bind<MongoProperties>("vaxcer.data.mongodb")

        val settings = properties.clientSettings().connectionPoolSettings
        assertEquals("documents", properties.database)
        assertEquals(2, settings.minSize)
        assertEquals(20, settings.maxSize)
        assertEquals(4, settings.maxConnecting)
        assertEquals(5000L, settings.getMaxConnectionIdleTime(MILLISECONDS))
        assertEquals(120000L, settings.getMaxConnectionLifeTime(MILLISECONDS))
        assertEquals(-1L, settings.getMaxWaitTime(MILLISECONDS))
    }

    @Test
    fun `invalid connection strings report the key without exposing credentials`() {
        val failure = assertFailsWith<IllegalArgumentException> {
            MongoProperties("mongodb://user:example-password@localhost:invalid", "documents").clientSettings()
        }

        assertEquals("Invalid vaxcer.data.mongodb.connection-string (example: mongodb://localhost:27017)", failure.message)
        assertNull(failure.cause)
    }
}
