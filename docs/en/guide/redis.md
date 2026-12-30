---
description: Use RedisOperations and the Lettuce coroutine API with vaxcer-data-redis
---

# Redis

Add `vaxcer-data-redis` and set the connection address to store values in Redis or share a lookup cache across instances.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-redis:1.5.0")
}
```

```toml
[vaxcer.data.redis]
url = "redis://localhost:6379/0"      # Use rediss:// for TLS or redis://:password@host for password authentication.
timeout = "5s"
```

Setting `vaxcer.data.redis.url` registers `Redis` and `RedisOperations` as Vaxels. The app connects to Redis at startup and does not start if the connection fails. After that, the whole app uses one Lettuce connection.

To let the app start when Redis does not respond, set `fail-fast = false` under `[vaxcer.data.redis]`. With this setting, the first command opens the connection. If the connection fails, that command fails and the next command connects again.

## RedisOperations

Inject `RedisOperations` to call Redis commands as `suspend` functions. Keys and values are of type `String`.

```kotlin
import org.vaxcer.core.Service
import org.vaxcer.data.redis.RedisOperations
import kotlin.time.Duration.Companion.minutes

@Service
class Drafts(private val redis: RedisOperations) {
    suspend fun save(id: String, json: String) = redis.set("draft:$id", json, ttl = 30.minutes)
    suspend fun load(id: String): String? = redis.get("draft:$id")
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

`getAndDelete`, `top`, and `rangeByScore` require Redis 6.2 or later. [Redis GETDEL](https://redis.io/docs/latest/commands/getdel/) · [Redis ZRANGE](https://redis.io/docs/latest/commands/zrange/)

Use a finite, positive `ttl` with `set` and `setIfAbsent`. A fraction of a millisecond rounds up. If you call `set` without a `ttl` or overwrite a key with `setMany`, the key loses its expiration. Passing zero or a negative duration to `expire` deletes the key immediately.

### Cursor scans

To read many entries in parts, use `scanKeys`, `scanHash`, `scanSet`, or `scanScored`. Each call reads one page from Redis. Use `match` to supply a Redis glob pattern.

```kotlin
var cursor = "0"
while (true) {
    val page = redis.scanKeys(cursor, match = "draft:*", count = 100)
    for (key in page.values) process(key)
    cursor = page.nextCursor ?: break
}
```

`count` is a hint for how many entries Redis should examine per call. Continue while `nextCursor` is present, even if a page is empty. A scan can return the same entry more than once. [Redis SCAN](https://redis.io/docs/latest/commands/scan/)

## Share a lookup cache across servers {#named-cache}

To share lookup results across instances, register the `Cache` that `redis.cache(...)` returns as a Vaxel. Services use the same `get`, `getOrLoad`, and `invalidate` functions as with a local cache. [Inject a cache and select its storage](./local-cache)

If the key and the value are both strings, create the cache with `redis.cache(namespace = "product-names", ttl = 5.minutes)`. For other types, supply a function that converts the key to a string and functions that convert the value to a string and back. This example registers a cache that finds a stock count by product ID.

```kotlin
import org.vaxcer.cache.Cache
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.data.redis.RedisOperations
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

Instances share a value when the namespace and the key are the same in one Redis database. All apps that use a namespace must convert keys and values in the same way. `encodeKey` must convert different keys to different strings. The cache stores its keys under `vaxcer:cache:v1:`. Do not use this prefix for other keys in your app.

`ttl` is the lifetime of a stored value. `loadLease` is how long one caller owns a lookup. It defaults to 30 seconds. Use a finite, positive duration for both.

When the cache has no value, only one caller runs the lookup function. Other callers that request the same key wait until the value is stored. If the lookup fails or is cancelled, a waiting caller takes over. In the following cases the lookup function can run more than once, so use a function that is safe to repeat.

- The lookup takes longer than `loadLease`. The lease does not renew during a lookup, so set it longer than a typical lookup.
- Redis fails or evicts the key because it has no memory left.
- Another caller calls `invalidate` during the lookup.

After you commit a change to the source data, call `invalidate(key)`. A lookup that started before the call can return the old value to its caller, but does not store it in the cache. `invalidate` returns `true` only if it removed a stored value.

## Cache a raw string key {#lookup-cache}

To choose the Redis key yourself, use `RedisOperations.getOrLoad` and `RedisOperations.invalidate`. Unlike `redis.cache(...)`, these functions do not prevent concurrent lookups.

This example caches a product name for five minutes. If Redis has a value, `getOrLoad` returns it without changing its expiration. If the key is missing, it reads the name with `products.name(id)` and stores it. Use a finite, positive `ttl`.

```kotlin
import org.vaxcer.core.Service
import org.vaxcer.data.redis.RedisOperations
import kotlin.time.Duration.Companion.minutes

@Service
class ProductNames(private val redis: RedisOperations, private val products: ProductRepository) {
    suspend fun name(id: Long): String =
        redis.getOrLoad("product:name:$id", ttl = 5.minutes) { products.name(id) }

    suspend fun invalidate(id: Long): Boolean = redis.invalidate("product:name:$id")
}
```

After you commit a product name change, call `invalidate` to remove the old name from the cache. It returns `true` if it deleted the key and `false` if the key was already absent. If the lookup function or Redis fails, `getOrLoad` stores no value and passes the error to the caller.

If several requests miss the same key at the same time, each can look up the product name. They do not overwrite a value that is already stored. A lookup that started before `invalidate` can store the old name again. The old name then stays for up to `ttl`.

`redis.cache(...)` does not read the values of these keys. If you use both, invalidate both when the data changes.

## Other commands

For commands that `RedisOperations` does not have, call `Redis.awaitCommands()`. It returns the `RedisCoroutinesCommands<String, String>` of Lettuce. This Lettuce API is experimental, so annotate the calling code with `@OptIn(ExperimentalLettuceCoroutinesApi::class)`.

```kotlin
import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import org.vaxcer.data.redis.Redis

@OptIn(ExperimentalLettuceCoroutinesApi::class)
suspend fun publish(redis: Redis, message: String) = redis.awaitCommands().publish("events", message)
```

While `BLPOP` or `XREAD BLOCK` waits for a response, other commands on the same connection wait too. For blocking reads or `WATCH` and `MULTI` transactions, open a dedicated connection with `Redis.client` and close it when finished.

With `fail-fast = false`, accessing `Redis.connection` or `Redis.commands` blocks the calling thread while the first connection opens. In a coroutine, use `awaitCommands()`.
