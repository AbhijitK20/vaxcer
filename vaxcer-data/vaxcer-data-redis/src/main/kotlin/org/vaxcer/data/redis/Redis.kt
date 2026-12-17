package org.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.api.coroutines
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import io.lettuce.core.codec.StringCodec
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.future.asDeferred
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/**
 * Configuration under `vaxcer.data.redis.*`.
 * ```toml
 * [vaxcer.data.redis]
 * url = "redis://localhost:6379/0"     # Use rediss:// for TLS or redis://:password@host for password authentication.
 * timeout = "5s"
 * ```
 */
public data class RedisProperties(
    val url: String,
    val timeout: Duration = 5.seconds,
    val clientName: String? = null,
) {
    override fun toString(): String = "RedisProperties(timeout=$timeout)"
}

/**
 * A shared Redis connection. Lettuce multiplexes requests on a single thread-safe connection.
 * The application closes the connection on shutdown.
 */
public class Redis @JvmOverloads constructor(properties: RedisProperties, failFast: Boolean = true) : AutoCloseable {
    public val client: RedisClient
    private val shared: SharedRedisConnection<Session>

    /** With deferred startup, this accessor blocks until the first connection opens. */
    public val connection: StatefulRedisConnection<String, String> get() = session().connection

    /** Connection target for diagnostic logs. */
    public val displayUrl: String

    init {
        val uri = try {
            RedisURI.create(properties.url).apply {
                timeout = properties.timeout.toJavaDuration()
                properties.clientName?.let { clientName = it }
            }
        } catch (_: Exception) {
            // Parser exceptions can include the original URI.
            throw IllegalArgumentException("Invalid vaxcer.data.redis.url (example: redis://localhost:6379/0)")
        }
        displayUrl = uri.displayEndpoint()
        client = try {
            RedisClient.create(uri)
        } catch (e: Exception) {
            throw IllegalStateException("Could not create the Redis client ($displayUrl, ${e.javaClass.simpleName})")
        }
        shared = SharedRedisConnection {
            try {
                client.connectAsync(StringCodec.UTF8, uri).handle { connection, error ->
                    if (error != null) throw connectionFailure(error)
                    log.info("Redis connected: {}", displayUrl)
                    Session(connection)
                }.asDeferred()
            } catch (e: Exception) {
                throw connectionFailure(e)
            }
        }
        if (failFast) {
            try {
                session()
            } catch (e: Exception) {
                try {
                    close()
                } catch (shutdown: Exception) {
                    log.warn("Could not close the Redis client after initialization failed ({}, {})", displayUrl, shutdown.javaClass.simpleName)
                }
                throw e
            }
        }
    }

    private fun connectionFailure(error: Throwable) =
        IllegalStateException("Could not connect to Redis ($displayUrl, ${error.javaClass.simpleName})")

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun session(): Session {
        val opening = shared.acquire()
        return if (opening.isCompleted) opening.getCompleted() else runBlocking { opening.await() }
    }

    /**
     * Provides all Lettuce coroutine commands. Lettuce marks this API experimental. Callers must use `@OptIn(ExperimentalLettuceCoroutinesApi::class)`.
     * [RedisOperations] exposes common commands without requiring opt-in.
     */
    @ExperimentalLettuceCoroutinesApi
    public val commands: RedisCoroutinesCommands<String, String> get() = session().commands

    /** Suspends until the shared connection opens. A failed initial connection can be retried on the next call. */
    @ExperimentalLettuceCoroutinesApi
    public suspend fun awaitCommands(): RedisCoroutinesCommands<String, String> = shared.acquire().await().commands

    override fun close() {
        shared.close()
        client.shutdown()
        log.info("Redis closed: {}", displayUrl)
    }

    @OptIn(ExperimentalLettuceCoroutinesApi::class)
    private class Session(val connection: StatefulRedisConnection<String, String>) {
        val commands = connection.coroutines()
    }

    private companion object {
        private val log = LoggerFactory.getLogger(Redis::class.java)
    }
}

/** Shares one connection attempt. Cancelling a caller waiting on the deferred leaves other callers attached. */
internal class SharedRedisConnection<T>(private val connect: () -> Deferred<T>) {
    private var current: Deferred<T>? = null
    private var closed = false

    @Synchronized
    fun acquire(): Deferred<T> {
        check(!closed) { "The Redis client is closed" }
        return current?.takeUnless { it.isCancelled } ?: connect().also { current = it }
    }

    @Synchronized
    fun close() {
        closed = true
        current?.cancel()
        current = null
    }
}

internal fun RedisURI.displayEndpoint(): String {
    fun address(uri: RedisURI): String {
        val host = uri.host?.removeSurrounding("[", "]") ?: return "Unix socket"
        return if (':' in host) "[$host]:${uri.port}" else "$host:${uri.port}"
    }
    return when {
        sentinels.isNotEmpty() -> "redis-sentinel://${sentinels.joinToString(",") { address(it) }}/$database"
        socket != null -> "Redis Unix socket (db=$database)"
        else -> "${if (isSsl) "rediss" else "redis"}://${address(this)}/$database"
    }
}
