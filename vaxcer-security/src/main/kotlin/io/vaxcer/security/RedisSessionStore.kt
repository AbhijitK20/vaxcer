package io.vaxcer.security

import io.vaxcer.data.redis.RedisOperations
import kotlin.time.Duration

/**
 * Keeps sessions in Redis, so that application instances share them. Requires `vaxcer-data-redis`.
 * Each session is one string key under [namespace] with a time to live.
 *
 * ```
 * @Configuration
 * class SessionConfig {
 *     @Vaxel
 *     fun sessionStore(redis: RedisOperations): SessionStore = RedisSessionStore(redis)
 * }
 * ```
 */
public class RedisSessionStore(private val redis: RedisOperations, private val namespace: String = "vaxcer:session") : SessionStore {
    override suspend fun load(id: String): String? = redis.get(key(id))

    override suspend fun save(id: String, data: String, ttl: Duration) {
        redis.set(key(id), data, ttl)
    }

    override suspend fun delete(id: String) {
        redis.delete(key(id))
    }

    private fun key(id: String) = "$namespace:$id"
}
