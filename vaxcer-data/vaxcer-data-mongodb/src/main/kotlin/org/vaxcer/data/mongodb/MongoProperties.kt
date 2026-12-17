package org.vaxcer.data.mongodb

import com.mongodb.ConnectionString
import com.mongodb.MongoClientSettings
import com.mongodb.MongoNamespace
import com.mongodb.event.ConnectionPoolListener
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.time.Duration

internal class MongoProperties(
    /** MongoDB connection URI. It can contain credentials. */
    val connectionString: String,
    /** Name of the database registered for injection. */
    val database: String,
    val pool: MongoPoolProperties = MongoPoolProperties(),
) {
    init {
        MongoNamespace.checkDatabaseNameValidity(database)
    }

    fun clientSettings(listener: ConnectionPoolListener? = null): MongoClientSettings {
        val uri = try {
            ConnectionString(connectionString)
        } catch (_: IllegalArgumentException) {
            // A driver parsing error can contain the original URI.
            throw IllegalArgumentException("Invalid vaxcer.data.mongodb.connection-string (example: mongodb://localhost:27017)")
        }
        return MongoClientSettings.builder()
            .applyConnectionString(uri)
            .applyToConnectionPoolSettings { builder ->
                pool.minSize?.let { builder.minSize(it) }
                pool.maxSize?.let { builder.maxSize(it) }
                pool.maxIdleTime?.let { builder.maxConnectionIdleTime(it.inWholeMilliseconds, MILLISECONDS) }
                pool.maxLifeTime?.let { builder.maxConnectionLifeTime(it.inWholeMilliseconds, MILLISECONDS) }
                pool.maxWaitTime?.let { builder.maxWaitTime(if (it.isNegative()) -1 else it.inWholeMilliseconds, MILLISECONDS) }
                listener?.let { builder.addConnectionPoolListener(it) }
            }
            .build()
    }
}

internal class MongoPoolProperties(
    /** Minimum connections per server. */
    val minSize: Int? = null,
    /** Maximum connections per server. Zero allows an unlimited number. */
    val maxSize: Int? = null,
    /** Maximum idle duration. Zero disables idle expiration. */
    val maxIdleTime: Duration? = null,
    /** Maximum connection lifetime. Zero disables lifetime expiration. */
    val maxLifeTime: Duration? = null,
    /** Maximum time to wait for a connection. A negative value disables the pool wait timeout. */
    val maxWaitTime: Duration? = null,
) {
    init {
        requirePoolDuration("max-idle-time", maxIdleTime)
        requirePoolDuration("max-life-time", maxLifeTime)
        requirePoolDuration("max-wait-time", maxWaitTime, allowNegative = true)
    }

    private fun requirePoolDuration(key: String, duration: Duration?, allowNegative: Boolean = false) {
        require(duration == null || duration.isFinite() && (allowNegative || !duration.isNegative())) {
            "vaxcer.data.mongodb.pool.$key must be ${if (allowNegative) "finite" else "finite and nonnegative"}"
        }
    }
}
