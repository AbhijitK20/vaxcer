---
description: Use RedisOperations and the Lettuce coroutine API with vaxcer-data-redis
---

# Redis

Add `vaxcer-data-redis` to connect to Redis.

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data-redis:1.4.0-SNAPSHOT")
}
```

```toml
[vaxcer.data.redis]
url = "redis://localhost:6379/0"      # Use rediss:// for TLS or redis://:password@host for password authentication.
timeout = "5s"
```

Setting `vaxcer.data.redis.url` registers `Redis` and `RedisOperations` as Vaxels. By default, the application connects to Redis at startup and fails to start if the connection fails.

To let the application start when Redis is unavailable, set `fail-fast = false` under `[vaxcer.data.redis]`. The first command opens the connection. Concurrent callers wait for the same connection attempt. If it fails, callers receive an error and the next call tries again. After a successful connection, the application shares one Lettuce connection.

## RedisOperations

Call common Redis commands as `suspend` functions. Keys and values are of type `String`.

```kotlin
import io.vaxcer.core.Service
import io.vaxcer.data.redis.RedisOperations
import kotlin.time.Duration.Companion.minutes

@Service
class SessionStore(private val redis: RedisOperations) {
    suspend fun save(id: String, json: String) = redis.set("session:$id", json, ttl = 30.minutes)
    suspend fun load(id: String): String? = redis.get("session:$id")
}
```

| Category | Functions |
|---|---|
| Strings and keys | `get`, `set(key, value, ttl)`, `setIfAbsent`, `getMany`, `setMany`, `getAndDelete`, `delete`, `exists`, `expire`, `ttl`, `scanKeys` |
| Counters | `increment(key, by)`, `decrement(key, by)` |
| Hashes | `hashGet`, `hashGetMany(key, vararg fields)`, `hashIncrement(key, field, by)`, `hashSet(key, map)`, `hashGetAll`, `hashDelete`, `scanHash` |
| Lists | `pushLeft`, `pushRight`, `popLeft`, `popRight`, `listLength`, `range` |
| Sets | `addToSet`, `removeFromSet`, `members`, `isMember`, `setSize`, `scanSet` |
| Sorted sets | `addScored`, `removeScored`, `score`, `rangeByRank`, `top(key, count)`, `rangeByScore`, `scanScored` |

`setMany(map)` writes multiple keys in one command. Overwriting an existing key also removes its expiration. [Redis MSET](https://redis.io/docs/latest/commands/mset/)

`getAndDelete(key)` reads a string value and deletes the key in the same command. It returns `null` if the key no longer exists. This command requires Redis 6.2 or later. [Redis GETDEL](https://redis.io/docs/latest/commands/getdel/)

Use a finite, positive TTL with `set` or `setIfAbsent`. Positive TTLs round up to the next whole millisecond. Passing zero or a negative duration to `expire` deletes the key immediately.

### Cursor scans

`scanKeys`, `scanHash`, `scanSet`, and `scanScored` read one page from Redis per call. Use `match` to supply a Redis glob pattern.

```kotlin
var cursor = "0"
while (true) {
    val page = redis.scanKeys(cursor, match = "session:*", count = 100)
    for (key in page.values) process(key)
    cursor = page.nextCursor ?: break
}
```

`count` is a hint for how many entries Redis should examine per call. Continue while `nextCursor` is present, even if a page is empty. A scan can return the same entry more than once. [Redis SCAN](https://redis.io/docs/latest/commands/scan/)

## Share a lookup cache across servers {#named-cache}

`redis.cache(namespace = "product-names", ttl = 5.minutes)` returns a `Cache<String, String>`. Inject it into a service to use the same `get`, `getOrLoad`, and `invalidate` methods as a local cache. [Inject a cache and select its storage](./local-cache)

For typed keys and values, encode the key as a string and supply both an encoder and a decoder for the value. This factory registers a cache for numeric product IDs and stock counts.

```kotlin
import io.vaxcer.cache.Cache
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.data.redis.RedisOperations
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Configuration
class StockCacheConfig {
    @Vaxel
    fun stockCache(redis: RedisOperations): Cache<Long, Int> = redis.cache(
        namespace = "product-stock",
        ttl = 5.minutes,
        encodeKey = Long::toString,
        encodeValue = Int::toString,
        decodeValue = String::toInt,
        loadLease = 10.seconds,
    )
}
```

Processes share entries when they use the same Redis primary, database, namespace, and encoded key. Use a nonblank namespace. In a given namespace, use the same key and value encodings in every application. Encode distinct keys as distinct strings. The cache uses Redis hashes under the reserved prefix `vaxcer:cache:v1:`. Keep application keys outside that prefix.

`ttl` sets the lifetime of a stored value. `loadLease` sets how long a caller owns a load. It defaults to 30 seconds. Use a positive, finite duration for both. Choose a lease longer than a typical lookup. It does not renew while the loader runs.

Other callers poll Redis until they can read the value or claim the lease. When a loader fails or is cancelled, another caller can retry. If the lease expires during a slow load, another caller can start a load while the first one is still running. A Redis failure or key eviction can also cause a repeat. Use a loader that can safely run again.

After committing a data change, call `invalidate(key)`. The cache checks the lease token before storing a result. A loader whose lease expired or was invalidated can return its result to its caller, but cannot write it to the cache. `invalidate` returns `true` only if it removed a live stored value. It returns `false` if it only revoked a load in progress.

## Cache a raw string key {#lookup-cache}

The existing `RedisOperations.getOrLoad` and `RedisOperations.invalidate` methods use the Redis string key supplied by the caller. The named cache returned by `redis.cache(...)` does not import values from those keys. It reads entries already stored in its namespace. If you use both caches during a migration, invalidate both keys when the product name changes.

This example caches a product name for five minutes. If the key exists, `getOrLoad` returns its value without extending its expiration. If the key is missing, it calls `products.name(id)` and caches the result. Use a positive, finite `ttl`.

```kotlin
import io.vaxcer.core.Service
import io.vaxcer.data.redis.RedisOperations
import kotlin.time.Duration.Companion.minutes

@Service
class ProductNames(private val redis: RedisOperations, private val products: ProductRepository) {
    suspend fun name(id: Long): String =
        redis.getOrLoad("product:name:$id", ttl = 5.minutes) { products.name(id) }

    suspend fun invalidate(id: Long): Boolean = redis.invalidate("product:name:$id")
}
```

After committing a product name change, call `invalidate` to remove the old name. It returns `true` if it deleted the key or `false` if the key was already absent. If the product lookup throws, `getOrLoad` passes the error to the caller without caching a value. Redis errors also reach the caller.

If several requests miss the same key, each can look up the product name. A request that finishes later leaves any value already cached by another request in place. A lookup that started before `invalidate` can write the old name back after the deletion.

## Other commands

For other commands, call `Redis.awaitCommands()` from a coroutine. With lazy connections, accessing `Redis.connection` or `Redis.commands` directly blocks the calling thread while the first connection opens.

While `BLPOP` or `XREAD BLOCK` waits for a response, other commands on the same connection wait too. For blocking reads or `WATCH` and `MULTI` transactions, open a dedicated connection with `Redis.client` and close it when finished.

Lettuce's `RedisCoroutinesCommands<String, String>` is experimental. Annotate code that calls it with `@OptIn(ExperimentalLettuceCoroutinesApi::class)`.

```kotlin
@OptIn(ExperimentalLettuceCoroutinesApi::class)
suspend fun publish(redis: Redis, message: String) = redis.awaitCommands().publish("events", message)
```
