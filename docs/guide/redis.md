---
description: vaxcer-data-redis의 RedisOperations와 Lettuce 코루틴 API
---

# Redis

Redis에 값을 저장하거나 여러 인스턴스가 조회 캐시를 공유하게 하려면 `vaxcer-data-redis`를 추가하고 연결 주소를 지정하세요.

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

`vaxcer.data.redis.url`을 지정하면 `Redis`와 `RedisOperations`가 Vaxel로 등록됩니다. 앱은 시작할 때 Redis에 연결하고, 연결에 실패하면 시작을 중단합니다. 연결된 뒤에는 앱 전체가 Lettuce 연결 하나를 사용합니다.

Redis가 응답하지 않아도 앱을 시작해야 한다면 `[vaxcer.data.redis]`에 `fail-fast = false`를 지정하세요. 이 설정에서는 첫 명령을 보낼 때 연결합니다. 연결에 실패하면 그 명령은 실패하고 다음 명령에서 다시 연결합니다.

## RedisOperations

`RedisOperations`를 주입받아 Redis 명령을 `suspend` 함수로 호출하세요. 키와 값의 타입은 `String`입니다.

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

| 종류 | 함수 |
|---|---|
| 문자열과 키 | `get`, `set(key, value, ttl)`, `setIfAbsent`, `getMany`, `setMany`, `getAndDelete`, `delete`, `exists`, `expire`, `ttl`, `scanKeys` |
| 카운터 | `increment(key, by)`, `decrement(key, by)` |
| 해시 | `hashGet`, `hashGetMany(key, vararg fields)`, `hashIncrement(key, field, by)`, `hashSet(key, map)`, `hashGetAll`, `hashDelete`, `scanHash` |
| 리스트 | `pushLeft`, `pushRight`, `popLeft`, `popRight`, `listLength`, `range` |
| 셋 | `addToSet`, `removeFromSet`, `members`, `isMember`, `setSize`, `scanSet` |
| 정렬 셋 | `addScored`, `removeScored`, `score`, `rangeByRank`, `top(key, count)`, `rangeByScore`, `scanScored` |

`getAndDelete`, `top`, `rangeByScore`는 Redis 6.2 이상에서 사용할 수 있습니다. [Redis GETDEL](https://redis.io/docs/latest/commands/getdel/) · [Redis ZRANGE](https://redis.io/docs/latest/commands/zrange/)

`set`과 `setIfAbsent`의 `ttl`에는 유한한 양수를 지정하세요. 밀리초보다 작은 단위는 올림합니다. `ttl` 없이 `set`을 호출하거나 `setMany`로 기존 키를 덮어쓰면 그 키의 만료 시간이 사라집니다. `expire`에 0이나 음수를 주면 키를 즉시 삭제합니다.

### 커서 조회

많은 항목을 나눠 읽으려면 `scanKeys`, `scanHash`, `scanSet`, `scanScored`를 사용하세요. 호출할 때마다 Redis에서 한 페이지를 읽습니다. `match`에는 Redis 글로브 패턴을 지정할 수 있습니다.

```kotlin
var cursor = "0"
while (true) {
    val page = redis.scanKeys(cursor, match = "draft:*", count = 100)
    for (key in page.values) process(key)
    cursor = page.nextCursor ?: break
}
```

`count`는 Redis가 한 번에 조사할 대략적인 항목 수입니다. 결과가 없더라도 `nextCursor`가 있으면 계속 읽으세요. 순회 중 같은 항목을 여러 번 받을 수 있습니다. [Redis SCAN 문서](https://redis.io/docs/latest/commands/scan/)

## 여러 서버에서 조회 캐시 공유하기 {#named-cache}

조회 결과를 여러 인스턴스가 공유하게 하려면 `redis.cache(...)`가 반환하는 `Cache`를 Vaxel로 등록하세요. 서비스에서는 로컬 캐시와 같은 `get`, `getOrLoad`, `invalidate`를 사용합니다. [캐시 주입과 저장소 선택](./local-cache)

키와 값이 모두 문자열이면 `redis.cache(namespace = "product-names", ttl = 5.minutes)`처럼 만듭니다. 다른 타입을 쓰려면 키를 문자열로 바꾸는 함수와 값을 문자열로 바꾸고 되돌리는 함수를 지정하세요. 다음 예제는 상품 번호로 재고 수량을 찾는 캐시를 등록합니다.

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

같은 Redis 데이터베이스에서 네임스페이스와 키가 같으면 인스턴스가 값을 공유합니다. 같은 네임스페이스를 쓰는 모든 앱은 키와 값을 같은 방식으로 변환해야 합니다. `encodeKey`는 서로 다른 키를 서로 다른 문자열로 바꿔야 합니다. 캐시는 `vaxcer:cache:v1:`로 시작하는 키에 저장합니다. 앱에서 이 접두사를 다른 용도로 쓰지 마세요.

`ttl`은 저장한 값의 유효 시간입니다. `loadLease`는 한 호출자가 조회를 독점하는 시간이고 기본값은 30초입니다. 둘 다 유한한 양수로 지정하세요.

캐시에 값이 없으면 한 호출자만 조회 함수를 실행합니다. 같은 키를 요청한 다른 호출자는 값이 저장될 때까지 기다립니다. 조회가 실패하거나 취소되면 기다리던 호출자가 조회를 이어받습니다. 다음 경우에는 조회 함수가 두 번 이상 실행될 수 있으므로 반복해도 안전한 함수를 사용하세요.

- 조회가 `loadLease`보다 오래 걸립니다. 실행 중에는 `loadLease`를 연장하지 않으므로 평소 조회 시간보다 길게 지정하세요.
- Redis에 장애가 생기거나 Redis가 메모리 부족으로 키를 제거합니다.
- 조회하는 동안 다른 호출자가 `invalidate`를 호출합니다.

원본 데이터의 변경을 커밋한 뒤 `invalidate(key)`를 호출하세요. 그 전에 시작한 조회는 호출자에게 이전 값을 반환할 수 있지만 캐시에는 저장하지 않습니다. `invalidate`는 저장된 값을 지웠을 때만 `true`를 반환합니다.

## 문자열 키를 직접 캐시하기 {#lookup-cache}

캐시할 Redis 키를 직접 정하려면 `RedisOperations.getOrLoad`와 `RedisOperations.invalidate`를 사용하세요. 이 방식은 `redis.cache(...)`와 달리 동시 조회를 막지 않습니다.

다음 예제는 상품 이름을 5분 동안 캐시합니다. `getOrLoad`는 Redis에 값이 있으면 만료 시각을 바꾸지 않고 그 값을 반환합니다. 키가 없으면 `products.name(id)`로 이름을 읽어 저장합니다. `ttl`에는 유한한 양수를 지정하세요.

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

상품 이름 변경을 커밋한 뒤 `invalidate`로 이전 이름을 캐시에서 삭제하세요. 키를 삭제하면 `true`, 이미 없으면 `false`를 반환합니다. 조회 함수나 Redis에서 오류가 발생하면 `getOrLoad`는 값을 저장하지 않고 오류를 호출자에게 전달합니다.

캐시에 값이 없을 때 여러 요청이 동시에 들어오면 각 요청이 상품 이름을 조회할 수 있습니다. 먼저 저장된 값은 덮어쓰지 않습니다. `invalidate`를 호출하기 전에 시작한 조회가 이전 이름을 다시 저장할 수 있습니다. 이 경우 이전 이름은 최대 `ttl` 동안 남습니다.

`redis.cache(...)`는 이 키의 값을 읽지 않습니다. 두 방식을 함께 쓴다면 데이터를 바꿀 때 양쪽을 모두 무효화하세요.

## 그 밖의 명령

`RedisOperations`에 없는 명령은 `Redis.awaitCommands()`로 호출하세요. 이 함수는 Lettuce의 `RedisCoroutinesCommands<String, String>`을 반환합니다. Lettuce의 실험적 API이므로 호출하는 코드에 `@OptIn(ExperimentalLettuceCoroutinesApi::class)`를 붙이세요.

```kotlin
import io.lettuce.core.ExperimentalLettuceCoroutinesApi
import org.vaxcer.data.redis.Redis

@OptIn(ExperimentalLettuceCoroutinesApi::class)
suspend fun publish(redis: Redis, message: String) = redis.awaitCommands().publish("events", message)
```

`BLPOP`이나 `XREAD BLOCK`이 응답을 기다리는 동안에는 같은 연결의 다른 명령도 기다립니다. 블로킹 읽기나 `WATCH`·`MULTI` 트랜잭션에는 `Redis.client`로 전용 연결을 열고 작업이 끝나면 닫으세요.

`fail-fast = false`일 때 `Redis.connection`이나 `Redis.commands`에 접근하면 첫 연결을 여는 동안 호출한 스레드가 멈춥니다. 코루틴에서는 `awaitCommands()`를 사용하세요.
