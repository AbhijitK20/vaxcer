---
description: vaxcer-data로 MySQL 또는 MariaDB에서 JSON 열을 읽고 쿼리 파라미터를 바인딩하기
---

# MySQL/MariaDB에서 vaxcer 사용하기

`DatabaseClient`를 주입받아 MySQL이나 MariaDB에서 SQL을 실행하거나 데이터 클래스를 테이블에 매핑하세요.

## 의존성 추가

`vaxcer-data` 모듈과 사용할 데이터베이스의 R2DBC 드라이버를 추가하고 [MySQL / MariaDB 연결](./)을 설정하세요.

### MySQL

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

### MariaDB

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")
}
```

## JSON 열 조회

다음 예제는 기본 키 `id BIGINT`와 `NULL`을 허용하는 `payload JSON` 열이 있는 `events` 테이블을 사용합니다.

```kotlin
import org.vaxcer.core.Repository
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.SqlJson

data class Event(val id: Long, val payload: SqlJson?)

@Repository
class EventRepository(private val db: DatabaseClient) {
    suspend fun find(id: Long): Event? =
        db.sql("SELECT id, payload FROM events WHERE id = :id")
            .bind("id", id).mapTo<Event>().oneOrNull()
}
```

행이 없으면 `find`는 `null`을 반환합니다. `payload`가 SQL `NULL`이면 `Event.payload`가 `null`이고, JSON `null`이면 `SqlJson("null")`입니다. [테이블 매핑](/reference/data-access#table-mapping) · [SQL로 조회](/reference/data-access#sql)

## 위치 바인딩

SQL에 `?`가 있으면 각 값을 인덱스로 바인딩하세요.

```kotlin
suspend fun updatePayload(db: DatabaseClient, id: Long, payload: SqlJson?): Long =
    db.sql("UPDATE events SET payload = ? WHERE id = ?")
        .bindNullable(0, payload).bind(1, id).execute()
```

인덱스는 `?`가 SQL에 나온 순서대로 `0`부터 시작합니다. 같은 값을 여러 `?`에 넣으려면 위치마다 바인딩하세요. [위치 바인딩](/reference/data-access#indexed-bindings)

## 행 잠금

InnoDB 테이블에서 행을 읽고 같은 트랜잭션에서 수정하려면 `forUpdate()`를 호출하세요. 조회 결과는 트랜잭션 안에서 수집하세요.

```kotlin
import org.vaxcer.data.DatabaseClient
import kotlinx.coroutines.flow.single

suspend fun clearPayload(db: DatabaseClient, id: Long) {
    val events = db.table("events", Event::id)
    db.transactional {
        val event = events.find {
            where(Event::id, id)
            forUpdate()
        }.single()
        if (event.payload != null) events.updateById(id, Event::payload, null)
    }
}
```

이 예제는 행을 잠그고 `payload`를 SQL `NULL`로 바꿉니다. 해당 ID의 행이 없으면 `single()`에서 `NoSuchElementException`이 발생합니다.

다른 트랜잭션의 변경만 막고 공유 잠금은 허용하려면 `forShare()`를 사용하세요. [행 잠금](/reference/data-access#row-locks)
