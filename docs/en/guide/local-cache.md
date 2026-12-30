---
description: Select local or Redis storage for lookup results through the Cache interface
---

# Caching lookups

Use `LocalCache` to reuse lookup results within one process, or Redis to share them across servers. You use both through the `Cache<K, V>` interface, so you can change the storage without changing the service code. The `vaxcer` dependency includes `Cache` and `LocalCache`.

All three `Cache` methods are suspending functions.

| Method | Behavior |
|---|---|
| `get(key)` | Reads a live value. Returns `null` if the entry is missing or expired. |
| `getOrLoad(key) { ... }` | Returns the cached value if there is one. Otherwise, runs the loader, stores the result, and returns it. If you invalidate the key during the load, the result is not stored. |
| `invalidate(key)` | Invalidates the key. Returns `true` only if it removed a live stored value. |

## Select a cache

This configuration stores up to 1,000 product names in process memory. Each name expires five minutes after the cache stores it. The app supplies `ProductRepository`.

```kotlin
import org.vaxcer.cache.Cache
import org.vaxcer.cache.LocalCache
import org.vaxcer.core.Configuration
import org.vaxcer.core.Service
import org.vaxcer.core.Vaxel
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

To share product names across servers, [add the Redis module and configure its connection URL](./redis). Import `org.vaxcer.data.redis.RedisOperations`, then replace the factory method in `CacheConfig` with the following method.

```kotlin
@Vaxel
fun productNamesCache(redis: RedisOperations): Cache<String, String> =
    redis.cache(namespace = "product-names", ttl = 5.minutes)
```

If you register several `Cache` instances, their type arguments alone do not distinguish them during injection. To select the product name cache above, annotate the `names` constructor parameter with `@Qualifier("productNamesCache")`. For the selection order, see [Constructor injection](./di#constructor-injection).

To use another storage system, implement `org.vaxcer.cache.Cache<K, V>` and return it from the same factory.

## Local cache behavior

Each `LocalCache` instance keeps its own entries. A restarted process starts with an empty cache. Calls through `asCache()` share the entries of the underlying `LocalCache`. Calling `get` and `invalidate` directly on `LocalCache` is synchronous.

Use a positive, finite `ttl` and a positive `maxEntries`. Reads keep the original expiration. At capacity, inserting a new entry removes the oldest entry by insertion time.

When several requests miss the same key, the first caller runs the loader in its coroutine. Other calls for that key await its result. Different keys can load concurrently. Do not call `getOrLoad` with the same key inside the loader. It would wait for its own result and never finish.

If the loader fails, waiting callers receive the exception. The next call can retry. If the call that runs the loader is cancelled, one of the waiting callers runs its own loader and the others wait for that result. Cancelling one waiting call lets the loader and the other callers continue.

After committing a product name change, call `invalidate(id)`. Only callers already participating in an earlier load can receive its result. The first request after invalidation starts a new load. If the key had only a load in progress and no stored value, `invalidate` returns `false`.

## Limit concurrent loads

To reduce the load on the database when the cache is empty, set `maxConcurrentLoads` to a positive integer. Omit it to allow any number of concurrent loads.

```kotlin
val names = LocalCache<String, String>(
    maxEntries = 1_000,
    ttl = 5.minutes,
    maxConcurrentLoads = 10,
)
```

This cache stores up to 1,000 product names and runs up to 10 loaders at a time. When all 10 are busy, callers can still read cached entries and await an existing load for the same key. If a caller needs a new load, `getOrLoad` immediately throws `org.vaxcer.cache.CacheLoadRejectedException`.

If an HTTP handler lets this exception propagate, `DefaultErrorHandler` returns `503 Service Unavailable`. The response does not show the load limit. `DefaultErrorHandler` does not log this exception.

A load frees its slot when it succeeds or fails, or when its last caller is cancelled. A waiting caller that takes over a cancelled load keeps the same slot. Calling `invalidate` leaves the loader running. It counts toward the limit until it finishes.
