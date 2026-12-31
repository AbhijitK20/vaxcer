---
description: Komapper로 PostgreSQL의 테이블을 조회하고 같은 트랜잭션에서 vaxcer SQL 실행하기
---

# PostgreSQL에서 Komapper 사용하기

`KomapperAdapter`를 주입받아 `DatabaseClient`와 같은 연결 풀에서 Komapper 쿼리를 실행하세요.

## 의존성 추가

`vaxcer-data-komapper` 모듈을 추가하고 [PostgreSQL 연결](./)을 설정하세요. `vaxcer-data`는 이 모듈에 포함되어 있습니다.

앱 모듈의 `build.gradle.kts`에 KSP 플러그인을 적용하세요. Komapper의 프로세서가 엔티티에서 쿼리용 메타모델을 생성합니다.

```kotlin
plugins {
    id("com.google.devtools.ksp") version "2.3.16"
}
```

그런 다음 의존성을 추가하세요. PostgreSQL 방언은 PostgreSQL R2DBC 드라이버를 함께 가져옵니다.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-komapper:1.5.0")
    ksp("org.komapper:komapper-processor:7.0.0")
    runtimeOnly("org.komapper:komapper-dialect-postgresql-r2dbc:7.0.0")
}
```

<!-- #region queries -->

## ID로 책 조회

다음 예제는 기존 `books` 테이블의 `id`와 `display_name` 열을 읽고, 책이 없으면 `null`을 반환합니다. 엔티티를 선언하면 KSP가 같은 패키지에 `Meta.catalogBook`을 생성합니다. [Komapper 엔티티 매핑](https://www.komapper.org/docs/reference/entity-class/)

```kotlin
package example.catalog

import org.vaxcer.data.komapper.KomapperAdapter
import org.komapper.annotation.KomapperEntity
import org.komapper.annotation.KomapperId
import org.komapper.annotation.KomapperTable
import org.komapper.core.dsl.Meta
import org.komapper.core.dsl.QueryDsl

@KomapperEntity
@KomapperTable("books")
data class CatalogBook(@KomapperId val id: Long, val displayName: String)

suspend fun byId(komapper: KomapperAdapter, id: Long): CatalogBook? = komapper.transaction {
    val books = Meta.catalogBook
    runQuery(QueryDsl.from(books).where { books.id eq id }).singleOrNull()
}
```

## vaxcer 쿼리와 트랜잭션 공유

바깥 트랜잭션을 `komapper.transaction`으로 시작하세요. 블록 안에서 같은 풀의 `db.sql`, `db.table`, `db.transactional`은 Komapper의 연결을 사용합니다. 쿼리는 순서대로 실행하세요. 예외가 블록 밖으로 나오면 Komapper가 양쪽의 변경을 함께 롤백합니다.

앞의 파일에 다음 함수를 추가하면 책 이름을 바꾸고 같은 데이터베이스의 `book_changes(book_id)`에 책 ID를 저장할 수 있습니다. 파일 위쪽의 import 목록에는 `org.vaxcer.data.DatabaseClient`를 추가하세요.

```kotlin
suspend fun rename(komapper: KomapperAdapter, db: DatabaseClient, book: CatalogBook) {
    komapper.transaction {
        runQuery(QueryDsl.update(Meta.catalogBook).single(book))
        db.sql("insert into book_changes (book_id) values (:id)").bind("id", book.id).execute()
    }
}
```

`db.transactional`을 먼저 시작하고 그 안에서 `komapper.transaction`을 호출하면 예외가 발생합니다. `komapper.database`로 별도 트랜잭션을 열면 vaxcer 쿼리는 그 트랜잭션에 참여하지 않습니다.

커밋 도중 취소되면 커밋이 끝날 때까지 기다립니다. [취소와 롤백](/reference/data-access#cancellation) · [어댑터 트랜잭션의 커밋 후 리스너](/reference/data-access#orm-after-commit)

## 어댑터 설정 변경

세션이나 타입 매핑을 바꾸려면 `KomapperAdapter(client, config)`에 `R2dbcDatabaseConfig`를 전달하고 앱의 [Vaxel](/guide/di)로 등록하세요. 트랜잭션을 공유하려면 세션의 연결 팩터리가 vaxcer 풀이거나, R2DBC의 `Wrapped`로 같은 풀을 반환해야 합니다.

<!-- #endregion queries -->
