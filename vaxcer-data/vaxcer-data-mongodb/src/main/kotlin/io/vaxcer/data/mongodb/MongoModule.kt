package io.vaxcer.data.mongodb

import com.mongodb.kotlin.client.coroutine.MongoClient
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.InjectionPoint
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.core.health.Health
import io.vaxcer.core.health.HealthIndicator
import org.bson.BsonDocument
import org.bson.BsonInt32

/** Registers the MongoDB coroutine client and database when `vaxcer.data.mongodb.connection-string` is set. */
public class MongoModule : VaxcerModule {
    override val name: String = "mongodb"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (!container.hasModuleProperty(name, "$PREFIX.connection-string")) return
        val properties = environment.bind<MongoProperties>(PREFIX)

        container.register(VaxelDefinition("mongoMetrics", MongoMetrics::class, fallbackFor = MongoClient::class, source = MODULE) { resolver ->
            MongoMetrics(resolver.resolve(InjectionPoint(PrometheusRegistry::class, optional = true)))
        })
        container.register(VaxelDefinition("mongoClient", MongoClient::class, fallback = true, source = MODULE) { resolver ->
            val metrics = resolver.resolve(InjectionPoint(MongoMetrics::class))!!.listener
            val client = MongoClient.create(properties.clientSettings(metrics))
            try {
                metrics?.register()
                client
            } catch (failure: Throwable) {
                try {
                    client.close()
                } catch (cleanup: Throwable) {
                    if (cleanup !== failure) failure.addSuppressed(cleanup)
                }
                throw failure
            }
        })
        container.register(VaxelDefinition("mongoDatabase", MongoDatabase::class, fallback = true, source = MODULE) { resolver ->
            resolver.resolve(InjectionPoint(MongoClient::class))!!.getDatabase(properties.database)
        })
        container.register(VaxelDefinition("mongoHealthIndicator", MongoHealthIndicator::class, source = MODULE) { resolver ->
            MongoHealthIndicator(resolver.resolve(InjectionPoint(MongoDatabase::class))!!)
        })
    }

    private companion object {
        const val PREFIX = "vaxcer.data.mongodb"
        const val MODULE = "vaxcer-data-mongodb"
    }
}

// The container closes dependencies after their clients, even when another Vaxel fails to start.
internal class MongoMetrics(registry: PrometheusRegistry?) : AutoCloseable {
    val listener = registry?.let(::MongoPoolMetrics)

    override fun close() {
        listener?.unregister()
    }
}

internal class MongoHealthIndicator(private val database: MongoDatabase) : HealthIndicator {
    override val name: String = "mongodb"

    override suspend fun check(): Health {
        database.runCommand(BsonDocument("ping", BsonInt32(1)))
        return Health.up()
    }
}
