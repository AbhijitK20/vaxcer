package io.vaxcer.data

import io.r2dbc.pool.ConnectionPool
import io.r2dbc.pool.ConnectionPoolConfiguration
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactories
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryOptions
import io.r2dbc.spi.ValidationDepth
import kotlinx.coroutines.reactive.awaitSingle
import org.slf4j.LoggerFactory
import reactor.core.publisher.Mono
import kotlin.time.toJavaDuration

/** Connection pool. The application closes it on shutdown. */
public class Database(properties: DatabaseProperties) : AutoCloseable {
    public val dialect: Dialect
    public val connectionFactory: ConnectionFactory
    private val pool: ConnectionPool

    /** URL for logs that identifies only the connection target. */
    public val displayUrl: String

    init {
        val options = properties.connectionOptions()
        val driver = options.getRequiredValue(ConnectionFactoryOptions.DRIVER).toString()
        dialect = Dialect.fromDriver(driver)
        displayUrl = buildString {
            append("r2dbc:$driver://")
            options.getValue(ConnectionFactoryOptions.HOST)?.let { append(it) }
            options.getValue(ConnectionFactoryOptions.PORT)?.let { append(':').append(it) }
            options.getValue(ConnectionFactoryOptions.DATABASE)?.let { append('/').append(it) }
        }

        val factory = ConnectionFactories.find(options)
            ?: error("No ${dialect.name} R2DBC driver on the classpath. Add the ${DRIVERS[dialect]} dependency")
        val pool = properties.pool
        val configuration = ConnectionPoolConfiguration.builder(factory)
            .name("vaxcer")
            .initialSize(pool.initialSize)
            .maxSize(pool.maxSize)
            .maxIdleTime(pool.maxIdleTime.toJavaDuration())
            .maxAcquireTime(pool.maxAcquireTime.toJavaDuration())
            .apply { pool.validationQuery?.let { validationQuery(it) } }
            .build()
        this.pool = ConnectionPool(configuration)
        connectionFactory = this.pool
        log.info("Database pool created: {} ({}, max {})", displayUrl, dialect, pool.maxSize)
    }

    override fun close() {
        pool.dispose()
        log.info("Database pool closed: {}", displayUrl)
    }

    private companion object {
        private val log = LoggerFactory.getLogger(Database::class.java)

        private val DRIVERS = mapOf(
            Dialect.POSTGRESQL to "org.postgresql:r2dbc-postgresql",
            Dialect.MYSQL to "io.asyncer:r2dbc-mysql",
            Dialect.MARIADB to "org.mariadb:r2dbc-mariadb",
        )
    }
}

/**
 * Validates one pooled connection. Reactor releases it once on success, failure, or cancellation,
 * even when cancellation arrives while the pool hands it over. A cancelled caller does not wait for the release.
 */
internal suspend fun Database.validateConnection(): Boolean =
    Mono.usingWhen(connectionFactory.create(), { Mono.from(it.validate(ValidationDepth.REMOTE)) }, Connection::close).awaitSingle()
