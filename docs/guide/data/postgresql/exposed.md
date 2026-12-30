---
description: Exposed로 PostgreSQL의 테이블을 조회하고 같은 트랜잭션에서 vaxcer SQL 실행하기
---

# PostgreSQL에서 Exposed 사용하기

`ExposedAdapter`를 주입받아 `DatabaseClient`와 같은 연결 풀에서 Exposed 쿼리를 실행하세요.

## 의존성 추가

`vaxcer-data-exposed` 모듈을 추가하고 [PostgreSQL 연결](./)을 설정하세요. `vaxcer-data`는 이 모듈에 포함되어 있습니다.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("org.postgresql:r2dbc-postgresql:1.1.3.RELEASE")
}
```

<!-- #region queries -->

## 책 제목 조회

다음 예제는 기존 `books` 테이블의 `display_name` 열을 읽습니다. 테이블을 Exposed의 `Table`로 선언하고, `exposed.transaction` 안에서 쿼리를 실행하세요.

```kotlin
import org.vaxcer.data.exposed.ExposedAdapter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.r2dbc.selectAll

object Books : Table("books") {
    val title = varchar("display_name", 200)
}

suspend fun titles(exposed: ExposedAdapter): List<String> = exposed.transaction {
    Books.selectAll().map { it[Books.title] }.toList()
}
```

## vaxcer 쿼리와 트랜잭션 공유

바깥 트랜잭션을 `exposed.transaction`으로 시작하세요. 블록 안에서 같은 풀의 `db.sql`, `db.table`, `db.transactional`은 Exposed의 연결을 사용합니다. 쿼리는 순서대로 실행하세요. 예외가 블록 밖으로 나오면 Exposed가 양쪽의 변경을 함께 롤백합니다.

다음 예제는 책 수를 같은 데이터베이스의 `book_counts(total)`에 저장합니다.

```kotlin
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.exposed.ExposedAdapter
import org.jetbrains.exposed.v1.r2dbc.selectAll

suspend fun recordBookCount(exposed: ExposedAdapter, db: DatabaseClient) {
    exposed.transaction {
        val count = Books.selectAll().count()
        db.sql("insert into book_counts (total) values (:total)").bind("total", count).execute()
    }
}
```

`db.transactional`을 먼저 시작하고 그 안에서 `exposed.transaction`을 호출하면 예외가 발생합니다. `exposed.database`로 별도 트랜잭션을 열면 vaxcer 쿼리는 그 트랜잭션에 참여하지 않습니다.

커밋 도중 취소되면 커밋 결과를 알 수 없습니다. [취소와 롤백](/reference/data-access#cancellation) · [어댑터 트랜잭션의 커밋 후 리스너](/reference/data-access#orm-after-commit)

## 어댑터 설정 변경

어댑터는 트랜잭션을 한 번만 시도합니다. 격리 수준을 바꾸려면 `ExposedAdapter(client) { defaultR2dbcIsolationLevel = IsolationLevel.READ_COMMITTED }`를 앱의 [Vaxel](/guide/di)로 등록하세요. `IsolationLevel`은 `io.r2dbc.spi` 패키지에 있습니다. [Exposed의 R2DBC 연결](https://www.jetbrains.com/help/exposed/working-with-connectionfactory.html)

<!-- #endregion queries -->
