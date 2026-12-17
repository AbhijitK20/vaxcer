package org.vaxcer.data

import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator

/** Reports DOWN when the pool cannot supply a connection that passes remote validation. */
internal class DatabaseHealthIndicator(private val database: Database) : HealthIndicator {
    override val name: String = "database"

    override suspend fun check(): Health =
        if (database.validateConnection()) Health.up() else Health.down(mapOf("reason" to "validation failed"))
}
