package org.vaxcer.data.mongodb

import com.mongodb.kotlin.client.coroutine.MongoClient
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator
import org.bson.BsonDocument
import org.bson.BsonInt32

/** Registers the MongoDB coroutine client and database when `vaxcer.data.mongodb.connection-string` is set. */
public class MongoModule : VaxcerModule {
    override val name: String = "mongodb"

    override fun configure(container: VaxelContainer): Unit = configure(container, javaClass.classLoader)

    internal fun configure(container: VaxelContainer, loader: ClassLoader) {
        val environment = container.environment
        if (!container.hasModuleProperty(name, "$PREFIX.connection-string")) return
        val properties = environment.bind<MongoProperties>(PREFIX)

        if (prometheusAvailable(loader)) {
            container.register(VaxelDefinition("mongoMetrics", MongoMetrics::class, fallbackFor = MongoClient::class, source = MODULE) { resolver ->
                MongoMetrics.create(resolver)
            })
        }
        container.register(VaxelDefinition("mongoClient", MongoClient::class, fallback = true, source = MODULE) { resolver ->
            val metrics = resolver.resolve(InjectionPoint(MongoMetrics::class, optional = true))?.listener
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

    private fun prometheusAvailable(loader: ClassLoader): Boolean = try {
        Class.forName("io.prometheus.metrics.core.metrics.Histogram", false, loader)
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    private companion object {
        const val PREFIX = "vaxcer.data.mongodb"
        const val MODULE = "vaxcer-data-mongodb"
    }
}

internal class MongoHealthIndicator(private val database: MongoDatabase) : HealthIndicator {
    override val name: String = "mongodb"

    override suspend fun check(): Health {
        database.runCommand(BsonDocument("ping", BsonInt32(1)))
        return Health.up()
    }
}
