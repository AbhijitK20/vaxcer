package org.vaxcer.security

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScriptOutputType
import org.vaxcer.data.redis.Redis
import kotlinx.coroutines.flow.toList
import kotlin.time.Duration

/**
 * Keeps sessions in Redis, so that application instances share them. Requires `vaxcer-data-redis`.
 * Each session is one hash key under [namespace] with a time to live. A Lua script applies each change atomically.
 *
 * ```
 * @Configuration
 * class SessionConfig {
 *     @Vaxel
 *     fun sessionStore(redis: Redis): SessionStore = RedisSessionStore(redis)
 * }
 * ```
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
public class RedisSessionStore(private val redis: Redis, private val namespace: String = "vaxcer:session") : SessionStore {
    override suspend fun load(id: String): Map<String, String>? {
        val values = redis.awaitCommands().hgetall(key(id)).toList().associate { it.key to it.value }
        return values.takeIf { it.isNotEmpty() }
    }

    override suspend fun create(id: String, values: Map<String, String>, ttl: Duration) {
        redis.awaitCommands().eval<Long>(CREATE, ScriptOutputType.INTEGER, arrayOf(key(id)), *arguments(values, ttl))
    }

    override suspend fun update(id: String, changes: Map<String, String?>, ttl: Duration): Boolean =
        redis.awaitCommands().eval<Long>(UPDATE, ScriptOutputType.INTEGER, arrayOf(key(id)), *arguments(changes, ttl)) == 1L

    override suspend fun delete(id: String) {
        redis.awaitCommands().del(key(id))
    }

    private fun key(id: String) = "$namespace:$id"

    /** The time to live in milliseconds, then a flag and a name for each change: `s` with a value to set, or `d` to delete. */
    private fun arguments(changes: Map<String, String?>, ttl: Duration): Array<String> = buildList {
        add(ttl.inWholeMilliseconds.coerceAtLeast(1).toString())
        for ((name, value) in changes) if (value == null) addAll(listOf("d", name)) else addAll(listOf("s", name, value))
    }.toTypedArray()

    private companion object {
        const val APPLY = """
            local i = 2
            while i <= #ARGV do
                if ARGV[i] == 's' then
                    redis.call('HSET', KEYS[1], ARGV[i + 1], ARGV[i + 2])
                    i = i + 3
                else
                    redis.call('HDEL', KEYS[1], ARGV[i + 1])
                    i = i + 2
                end
            end
            redis.call('PEXPIRE', KEYS[1], ARGV[1])
            return 1
        """

        // A session always holds its creation time, so a created session is never an empty hash that Redis would drop.
        const val CREATE = "redis.call('DEL', KEYS[1])\n$APPLY"

        /** Changes the session only while it exists, so that a deleted session does not come back. */
        const val UPDATE = "if redis.call('EXISTS', KEYS[1]) == 0 then return 0 end\n$APPLY"
    }
}
