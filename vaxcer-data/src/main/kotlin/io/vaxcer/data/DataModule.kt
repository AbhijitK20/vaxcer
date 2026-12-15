package io.vaxcer.data

import io.vaxcer.core.ConnectionPoolObserver
import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelCreationException
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.core.container.InjectionPoint
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Registers the [Database] and [DatabaseClient] Vaxels when `vaxcer.data.datasource.url` is set. */
public class DataModule : VaxcerModule {
    override val name: String = "data"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (!container.hasModuleProperty(name, "vaxcer.data.datasource.url")) return

        container.register(VaxelDefinition("database", Database::class, fallback = true, source = "vaxcer-data") { resolver ->
            val properties = environment.bind<DatabaseProperties>("vaxcer.data.datasource")
            val observer = resolver.resolve(InjectionPoint(ConnectionPoolObserver::class, optional = true))
            val database = Database(properties, observer)
            if (properties.failFast) verify(database, properties)
            database
        })
        container.register(VaxelDefinition("databaseClient", DatabaseClient::class, fallback = true, source = "vaxcer-data") { resolver ->
            DatabaseClient(resolver.resolve(InjectionPoint(Database::class))!!)
        })
        container.register(VaxelDefinition("databaseHealthIndicator", DatabaseHealthIndicator::class, source = "vaxcer-data") { resolver ->
            DatabaseHealthIndicator(resolver.resolve(InjectionPoint(Database::class))!!)
        })
    }

    /** Checks the connection once on the main thread during startup. */
    private fun verify(database: Database, properties: DatabaseProperties) {
        try {
            runBlocking {
                withTimeout(properties.pool.maxAcquireTime) {
                    check(database.validateConnection()) { "Database connection validation failed" }
                }
            }
        } catch (e: Throwable) {
            database.close()
            throw VaxelCreationException("Could not connect to the database (${database.displayUrl}): ${e.message}", e)
        }
    }
}
