---
description: vaxcer-data로 MySQL 또는 MariaDB에서 JSON 열을 읽고 쿼리 파라미터를 바인딩하기
---

# Vaxcer로 MySQL / MariaDB 사용하기

`build.gradle.kts`에 SQL 모듈과 사용할 DB의 R2DBC 드라이버 하나를 추가하세요. 다음은 MySQL 설정입니다.

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data:1.4.0-SNAPSHOT")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

MariaDB를 사용한다면 `runtimeOnly` 줄을 `runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")`로 바꾸세요. [MySQL / MariaDB 연결](./)에서 해당 드라이버의 URL을 확인하세요.

## JSON 열 조회

다음 예제는 기본 키 `id BIGINT`와 `NULL`을 허용하는 `payload JSON` 열이 있는 `events` 테이블을 사용합니다. 이름으로 바인딩하면 Vaxcer가 `:id`를 드라이버의 `?`로 변환합니다.

```kotlin
import io.vaxcer.core.Repository
import io.vaxcer.data.DatabaseClient
import io.vaxcer.data.SqlJson

data class Event(val id: Long, val payload: SqlJson?)

@Repository
class EventRepository(private val db: DatabaseClient) {
    suspend fun find(id: Long): Event? =
        db.sql("SELECT id, payload FROM events WHERE id = :id")
            .bind("id", id).mapTo<Event>().oneOrNull()
}
```

행이 없으면 `find`는 `null`을 반환합니다. 행의 `payload`가 SQL `NULL`이면 `Event.payload`가 `null`입니다. JSON 리터럴 `null`을 저장한 행에서는 `SqlJson("null")`을 받습니다. [테이블 매핑](/reference/data-access#table-mapping) · [SQL 조회](/reference/data-access#sql)

## 위치 바인딩

기존 SQL에 `?`가 있으면 각 값이 들어갈 위치를 지정하세요.

```kotlin
suspend fun updatePayload(db: DatabaseClient, id: Long, payload: SqlJson?): Long =
    db.sql("UPDATE events SET payload = ? WHERE id = ?")
        .bindNullable(0, payload).bind(1, id).execute()
```

인덱스는 SQL에 나온 순서대로 0부터 시작합니다. 같은 값을 여러 `?`에 넣을 때는 각 위치에 바인딩하세요. `bindNullable`은 `SqlJson`의 텍스트 또는 SQL `NULL`을 전달합니다. [위치 바인딩](/reference/data-access#indexed-bindings)

## 행 잠금

InnoDB 테이블에서 행을 읽고 같은 트랜잭션에서 수정하려면 `forUpdate()`를 호출하세요. 조회 결과는 트랜잭션 안에서 수집하세요.

```kotlin
import io.vaxcer.data.DatabaseClient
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

이 예제는 `FOR UPDATE`로 행을 잠그고 `payload`를 SQL `NULL`로 바꿉니다. 해당 ID의 행이 없으면 `single()`에서 `NoSuchElementException`이 발생합니다.

행을 읽는 동안 다른 트랜잭션의 변경을 막고 여러 트랜잭션이 공유 잠금을 얻을 수 있게 하려면 `forShare()`를 사용하세요. MySQL과 MariaDB에서는 `LOCK IN SHARE MODE`로 실행합니다.
