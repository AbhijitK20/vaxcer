package org.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScriptOutputType
import org.vaxcer.cache.Cache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.time.Duration

/** Each Redis hash holds either a loader's ownership token or an encoded value. */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
internal class RedisCache<K : Any, V : Any>(
    private val redis: Redis,
    namespace: String,
    ttl: Duration,
    private val encodeKey: (K) -> String,
    private val encodeValue: (V) -> String,
    private val decodeValue: (String) -> V,
    loadLease: Duration,
) : Cache<K, V> {
    init {
        require(namespace.isNotBlank()) { "Redis cache namespace must not be blank" }
    }

    private val prefix = "vaxcer:cache:v1:${namespace.length}:$namespace:"
    private val ttlMillis = ttl.toRedisTtlMillis().toString()
    private val leaseMillis = loadLease.toRedisTtlMillis().toString()

    override suspend fun get(key: K): V? =
        redis.awaitCommands().hget(prefix + encodeKey(key), "value")?.let(decodeValue)

    override suspend fun getOrLoad(key: K, load: suspend () -> V): V {
        val keys = arrayOf(prefix + encodeKey(key))
        val commands = redis.awaitCommands()
        val token = UUID.randomUUID().toString()
        val context = currentCoroutineContext()
        var retryMillis = 10L
        while (true) {
            context.ensureActive()
            val reply = try {
                val state = checkNotNull(commands.eval<String>(ACQUIRE, ScriptOutputType.VALUE, keys, token, leaseMillis))
                if (state == "L") {
                    context.ensureActive()
                    val value = load()
                    val encoded = encodeValue(value)
                    context.ensureActive()
                    commands.eval<Long>(PUBLISH, ScriptOutputType.INTEGER, keys, token, encoded, ttlMillis)
                    return value
                }
                state
            } catch (failure: Throwable) {
                // Redis might have granted the lease even if the caller did not receive its reply.
                try {
                    // Await the asynchronous release without re-entering a saturated worker queue.
                    withContext(NonCancellable + Dispatchers.Unconfined) {
                        commands.eval<Long>(RELEASE, ScriptOutputType.INTEGER, keys, token)
                    }
                } catch (cleanup: Throwable) {
                    if (failure !== cleanup) failure.addSuppressed(cleanup)
                }
                throw failure
            }
            if (reply.startsWith("V")) return decodeValue(reply.substring(1))
            check(reply == "W") { "Unexpected Redis cache response" }
            delay(retryMillis)
            retryMillis = (retryMillis * 2).coerceAtMost(100L)
        }
    }

    override suspend fun invalidate(key: K): Boolean =
        redis.awaitCommands().eval<Long>(INVALIDATE, ScriptOutputType.INTEGER, prefix + encodeKey(key)) == 1L

    private companion object {
        val ACQUIRE = """
            local value = redis.call('HGET', KEYS[1], 'value')
            if value then return 'V' .. value end
            local owner = redis.call('HGET', KEYS[1], 'owner')
            if owner == ARGV[1] then return 'L' end
            if owner then return 'W' end
            redis.call('HSET', KEYS[1], 'owner', ARGV[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 'L'
        """.trimIndent()

        val PUBLISH = """
            if redis.call('HGET', KEYS[1], 'owner') ~= ARGV[1] then return 0 end
            redis.call('HSET', KEYS[1], 'value', ARGV[2])
            redis.call('HDEL', KEYS[1], 'owner')
            return redis.call('PEXPIRE', KEYS[1], ARGV[3])
        """.trimIndent()

        val RELEASE = """
            if redis.call('HGET', KEYS[1], 'owner') ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
        """.trimIndent()

        val INVALIDATE = """
            local hadValue = redis.call('HEXISTS', KEYS[1], 'value')
            redis.call('DEL', KEYS[1])
            return hadValue
        """.trimIndent()
    }
}
