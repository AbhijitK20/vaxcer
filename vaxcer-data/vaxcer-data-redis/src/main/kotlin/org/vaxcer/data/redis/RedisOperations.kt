package org.vaxcer.data.redis

import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import io.lettuce.core.ScanArgs
import io.lettuce.core.ScanCursor
import io.lettuce.core.SetArgs
import io.lettuce.core.ZRange
import io.lettuce.core.api.coroutines.RedisCoroutinesCommands
import org.vaxcer.cache.Cache
import kotlinx.coroutines.flow.toList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** One Redis SCAN result. A null [nextCursor] marks the last page. */
public class RedisScanPage<T>(public val values: T, public val nextCursor: String?)

internal fun <T> ScanCursor.toScanPage(values: T): RedisScanPage<T> =
    RedisScanPage(values, cursor.takeUnless { isFinished })

internal fun Duration.toRedisTtlMillis(): Long {
    require(isPositive() && isFinite()) { "Redis TTL must be positive and finite" }
    val millis = inWholeMilliseconds
    return if (this == millis.milliseconds) millis else millis + 1
}

/**
 * Suspending functions for common Redis commands. Values are strings. Serialize objects before storing them.
 *
 * ```
 * redis.set("session:$id", token, ttl = 30.minutes)
 * val token = redis.get("session:$id")
 * val views = redis.increment("views:$postId")
 * ```
 */
@OptIn(ExperimentalLettuceCoroutinesApi::class)
public class RedisOperations(private val redis: Redis) {
    private suspend fun commands(): RedisCoroutinesCommands<String, String> = redis.awaitCommands()

    /** Opens a shared string cache. Use the same namespace on each server that shares its values. */
    public fun cache(namespace: String, ttl: Duration, loadLease: Duration = 30.seconds): Cache<String, String> =
        cache(namespace, ttl, { it }, { it }, { it }, loadLease)

    /**
     * Opens a shared cache with application-defined encodings. Use a distinct namespace for each data format.
     * [encodeKey] must produce a stable, unique string for each key. [decodeValue] must reverse [encodeValue].
     * [ttl] starts when a value is stored. Choose a [loadLease] longer than the expected load time.
     */
    public fun <K : Any, V : Any> cache(
        namespace: String,
        ttl: Duration,
        encodeKey: (K) -> String,
        encodeValue: (V) -> String,
        decodeValue: (String) -> V,
        loadLease: Duration = 30.seconds,
    ): Cache<K, V> = RedisCache(redis, namespace, ttl, encodeKey, encodeValue, decodeValue, loadLease)

    // ---------- Strings ----------

    public suspend fun get(key: String): String? = commands().get(key)

    /**
     * Returns the cached string or calls [load] and caches the result for [ttl].
     * A cache hit keeps its current expiration. Concurrent misses can run more than one loader.
     * The first writer wins. If its value expires or is invalidated before the second read,
     * this call returns its own loaded value without writing it again.
     */
    public suspend fun getOrLoad(key: String, ttl: Duration, load: suspend () -> String): String {
        val ttlMillis = ttl.toRedisTtlMillis()
        val commands = commands()
        commands.get(key)?.let { return it }
        val loaded = load()
        val stored = commands.set(key, loaded, SetArgs().nx().px(ttlMillis))
        return if (stored == "OK") loaded else commands.get(key) ?: loaded
    }

    /** Deletes the cached value. Returns true if the key existed. An active loader can populate it again. */
    public suspend fun invalidate(key: String): Boolean = delete(key) > 0

    /** Reads and deletes a string in one command. Requires Redis 6.2 or later. */
    public suspend fun getAndDelete(key: String): String? = commands().getdel(key)

    /** Sets the expiration when [ttl] is supplied. Rounds a positive, finite TTL up to a whole millisecond. */
    public suspend fun set(key: String, value: String, ttl: Duration? = null) {
        if (ttl == null) commands().set(key, value) else commands().set(key, value, SetArgs().px(ttl.toRedisTtlMillis()))
    }

    /** Sets the key only if it is absent. Applies the same TTL rules as [set]. Returns true when set. */
    public suspend fun setIfAbsent(key: String, value: String, ttl: Duration? = null): Boolean {
        val args = SetArgs().nx().apply { ttl?.let { px(it.toRedisTtlMillis()) } }
        return commands().set(key, value, args) == "OK"
    }

    /** Atomically writes all entries and clears any previous expiration on these keys. */
    public suspend fun setMany(values: Map<String, String>) {
        if (values.isNotEmpty()) commands().mset(values)
    }

    public suspend fun getMany(vararg keys: String): Map<String, String?> {
        if (keys.isEmpty()) return emptyMap()
        return commands().mget(*keys).toList().associate { it.key to it.getValueOrElse(null) }
    }

    // ---------- Keys ----------

    /** Returns the number of keys deleted. */
    public suspend fun delete(vararg keys: String): Long = if (keys.isEmpty()) 0 else commands().del(*keys) ?: 0

    public suspend fun exists(key: String): Boolean = (commands().exists(key) ?: 0) > 0

    public suspend fun scanKeys(cursor: String = "0", match: String? = null, count: Int = 100): RedisScanPage<List<String>> {
        val page = checkNotNull(commands().scan(ScanCursor.of(cursor), scanArgs(match, count)))
        return page.toScanPage(page.keys)
    }

    /** Expires an existing key. A nonpositive [ttl] deletes the key immediately. Returns false if the key is missing. */
    public suspend fun expire(key: String, ttl: Duration): Boolean =
        commands().pexpire(key, if (ttl <= Duration.ZERO) 0L else ttl.toRedisTtlMillis()) == true

    /** Remaining time to live, or null if the key is missing or has no expiration. */
    public suspend fun ttl(key: String): Duration? {
        val millis = commands().pttl(key) ?: return null
        return if (millis < 0) null else millis.milliseconds
    }

    // ---------- Counters ----------

    public suspend fun increment(key: String, by: Long = 1): Long = commands().incrby(key, by)!!

    public suspend fun decrement(key: String, by: Long = 1): Long = commands().decrby(key, by)!!

    // ---------- Hashes ----------

    public suspend fun hashGet(key: String, field: String): String? = commands().hget(key, field)

    public suspend fun hashGetMany(key: String, vararg fields: String): Map<String, String?> =
        if (fields.isEmpty()) emptyMap() else commands().hmget(key, *fields).toList().associate { it.key to it.getValueOrElse(null) }

    public suspend fun hashIncrement(key: String, field: String, by: Long = 1): Long = checkNotNull(commands().hincrby(key, field, by))

    public suspend fun scanHash(key: String, cursor: String = "0", match: String? = null, count: Int = 100): RedisScanPage<Map<String, String>> {
        val page = checkNotNull(commands().hscan(key, ScanCursor.of(cursor), scanArgs(match, count)))
        return page.toScanPage(page.map)
    }

    public suspend fun hashSet(key: String, values: Map<String, String>) {
        if (values.isNotEmpty()) commands().hset(key, values)
    }

    public suspend fun hashGetAll(key: String): Map<String, String> =
        commands().hgetall(key).toList().associate { it.key to it.value }

    public suspend fun hashDelete(key: String, vararg fields: String): Long = if (fields.isEmpty()) 0 else commands().hdel(key, *fields) ?: 0

    // ---------- Lists ----------

    public suspend fun pushLeft(key: String, vararg values: String): Long = commands().lpush(key, *values) ?: 0

    public suspend fun pushRight(key: String, vararg values: String): Long = commands().rpush(key, *values) ?: 0

    public suspend fun popLeft(key: String): String? = commands().lpop(key)

    public suspend fun popRight(key: String): String? = commands().rpop(key)

    public suspend fun listLength(key: String): Long = checkNotNull(commands().llen(key))

    /** Includes [end]. Use -1 to read through the last element. */
    public suspend fun range(key: String, start: Long = 0, end: Long = -1): List<String> = commands().lrange(key, start, end)

    // ---------- Sets ----------

    public suspend fun addToSet(key: String, vararg members: String): Long = commands().sadd(key, *members) ?: 0

    public suspend fun removeFromSet(key: String, vararg members: String): Long = commands().srem(key, *members) ?: 0

    public suspend fun members(key: String): Set<String> = commands().smembers(key).toList().toSet()

    public suspend fun setSize(key: String): Long = checkNotNull(commands().scard(key))

    public suspend fun scanSet(key: String, cursor: String = "0", match: String? = null, count: Int = 100): RedisScanPage<List<String>> {
        val page = checkNotNull(commands().sscan(key, ScanCursor.of(cursor), scanArgs(match, count)))
        return page.toScanPage(page.values)
    }

    public suspend fun isMember(key: String, member: String): Boolean = commands().sismember(key, member) == true

    // ---------- Sorted sets ----------

    public suspend fun addScored(key: String, member: String, score: Double): Long = commands().zadd(key, score, member) ?: 0

    public suspend fun score(key: String, member: String): Double? = commands().zscore(key, member)

    public suspend fun removeScored(key: String, vararg members: String): Long =
        if (members.isEmpty()) 0 else checkNotNull(commands().zrem(key, *members))

    public suspend fun scanScored(key: String, cursor: String = "0", match: String? = null, count: Int = 100): RedisScanPage<List<Pair<String, Double>>> {
        val page = checkNotNull(commands().zscan(key, ScanCursor.of(cursor), scanArgs(match, count)))
        return page.toScanPage(page.values.map { it.value to it.score })
    }

    /** Returns members in ascending score order, including [end]. */
    public suspend fun rangeByRank(key: String, start: Long = 0, end: Long = -1): List<String> = commands().zrange(key, start, end).toList()

    /** Returns the top [count] members and their scores in descending order. A nonpositive [count] returns an empty list. */
    public suspend fun top(key: String, count: Long): List<Pair<String, Double>> {
        if (count <= 0) return emptyList()
        return commands().zrangeWithScores(key, ZRange.byIndex(0, count - 1).rev()).toList().map { it.value to it.score }
    }

    public suspend fun rangeByScore(key: String, min: Double, max: Double): List<String> =
        commands().zrange(key, ZRange.byScore(min, max)).toList()

    private fun scanArgs(pattern: String?, count: Int): ScanArgs {
        require(count > 0) { "SCAN count must be positive" }
        return ScanArgs().limit(count.toLong()).apply { pattern?.let { match(it) } }
    }
}
