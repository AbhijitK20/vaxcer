---
description: Select local or Redis storage for lookup results through the Cache interface.
---

# Caching lookups

Use `LocalCache` to reuse lookup results within one process, or Redis to share them across servers. The `vaxcer` dependency includes `Cache<K, V>` and `LocalCache<K, V>`. Inject `Cache` into the service constructor and choose the storage in a `@Configuration` factory method.

All three `Cache` methods are suspending functions.

| Method | Behavior |
|---|---|
| `get(key)` | Reads a live value. Returns `null` if the entry is missing or expired. |
| `getOrLoad(key) { … }` | Returns the cached value on a hit or the lookup result on a miss. Invalidating the key during the load prevents the cache from storing that result. |
| `invalidate(key)` | Invalidates the key. Returns `true` only if it removed a live stored value. |

## Select a cache

This configuration stores up to 1,000 product names in process memory. Each name expires five minutes after the cache stores it.

```kotlin
import io.vaxcer.cache.Cache
import io.vaxcer.cache.LocalCache
import io.vaxcer.core.Configuration
import io.vaxcer.core.Service
import io.vaxcer.core.Vaxel
import kotlin.time.Duration.Companion.minutes

@Service
class ProductNames(
    private val names: Cache<String, String>,
    private val products: ProductRepository,
) {
    suspend fun name(id: String): String = names.getOrLoad(id) { products.name(id) }

    suspend fun invalidate(id: String): Boolean = names.invalidate(id)
}

@Configuration
class CacheConfig {
    @Vaxel
    fun productNamesCache(): Cache<String, String> =
        LocalCache<String, String>(maxEntries = 1_000, ttl = 5.minutes).asCache()
}
```

To share product names across servers, [add the Redis module and configure its connection URL](./redis). Import `io.vaxcer.data.redis.RedisOperations`, then replace the factory method in `CacheConfig` with the following method.

```kotlin
@Vaxel
fun productNamesCache(redis: RedisOperations): Cache<String, String> =
    redis.cache(namespace = "product-names", ttl = 5.minutes)
```

If you register several `Cache` instances, their type arguments alone do not distinguish them during injection. To select the product name cache above, annotate the `names` constructor parameter with `@Qualifier("productNamesCache")`. [Constructor injection](./di#constructor-injection)

To use another storage system, implement `io.vaxcer.cache.Cache<K, V>` and return it from the same factory.

## Local cache behavior

Each `LocalCache` instance keeps its own entries. A restarted process starts with an empty cache. Calls through `asCache()` share the entries of the underlying `LocalCache`. Calling `get` and `invalidate` directly on `LocalCache` is synchronous.

Use a positive, finite `ttl` and a positive `maxEntries`. Reads keep the original expiration. At capacity, inserting a new entry removes the oldest entry by insertion time.

When several requests miss the same key, the first caller runs the loader in its coroutine. Other calls for that key await its result. Different keys can load concurrently. Avoid a loader that recursively requests its own key and waits for itself.

If the loader fails or is cancelled, waiting callers receive the exception. The next call can retry. Cancelling one waiting call lets the loader and the other callers continue.

After committing a product name change, call `invalidate(id)`. Only callers already participating in an earlier load can receive its result. The first request after invalidation can start a new load immediately. If the key had only a load in progress, `invalidate` returns `false`.
