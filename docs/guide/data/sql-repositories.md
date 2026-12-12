---
description: Kotlin 인터페이스에 SELECT 쿼리를 선언하고 KSP로 구현을 생성하는 방법
---

# SQL 저장소

`@Repository` 인터페이스에 `@Select`로 쿼리를 선언하면 KSP가 컴파일할 때 구현을 생성합니다. 인터페이스를 선언할 모듈에 `vaxcer-data`를 추가하고 [vaxcer KSP 프로세서](../ksp)를 적용하세요. 앱에는 `DatabaseClient`를 사용할 수 있도록 데이터소스를 설정하세요. [데이터베이스 연결](./rdb/)

## 저장소 선언 {#declare-repository}

앱이 스캔하는 패키지에 최상위 인터페이스를 선언하세요. 각 쿼리는 추상 `suspend` 함수로 선언합니다. 이 인터페이스에는 타입 파라미터, 상위 인터페이스, 프로퍼티를 선언할 수 없습니다.

```kotlin
package com.example

import io.vaxcer.core.Repository
import io.vaxcer.data.Select

data class RoleSummary(val id: Long, val name: String)

@Repository
interface AccountRoles {
    @Select("""
        SELECT r.id FROM account_roles ar JOIN roles r ON r.id = ar.role_id
        WHERE ar.account_id = :accountId ORDER BY r.id
    """)
    suspend fun findIds(accountId: Long): List<Long>

    @Select("SELECT id, name FROM roles WHERE id = :id")
    suspend fun find(id: Long): RoleSummary?
}
```

서비스의 생성자로 `AccountRoles`를 주입받으세요. `findIds(accountId)`는 쿼리에 지정한 순서대로 역할 ID를 반환합니다. `find(id)`는 해당 역할을 반환하고, 없으면 `null`을 반환합니다. 두 함수는 주입받은 `DatabaseClient`로 쿼리를 실행합니다. `db.transactional` 블록에서 호출하면 같은 트랜잭션에 참여합니다.

## 쿼리 파라미터 바인딩

함수마다 `SELECT` 문 하나를 작성하세요. 앞쪽 주석과 문장 끝의 세미콜론 하나를 사용할 수 있습니다. `:accountId`처럼 파라미터 이름을 Kotlin 인자 이름과 일치시키세요. 같은 이름을 여러 번 써도 인자는 하나만 선언하세요. 읽기 전용 접근을 강제하려면 데이터베이스 권한을 설정하세요.

KSP는 데이터베이스에 연결하지 않고 바인딩할 인자가 없는 SQL 파라미터와 사용하지 않는 Kotlin 인자를 함께 보고합니다. PostgreSQL과 MySQL·MariaDB가 다르게 해석하는 이름은 빌드 오류로 처리하지 않습니다. 저장소를 생성할 때 실제 데이터베이스의 문법으로 다시 검사합니다.

## 반환형 선택

`T`에는 구체적인 행 타입이나 스칼라 타입을 사용하세요. 행을 객체로 매핑할 때 열 이름이 생성자 프로퍼티 이름과 다르면 SQL 별칭으로 맞추세요.

| 반환형 | 결과가 0행일 때 | 결과가 여러 행일 때 |
|---|---|---|
| `List<T>` | 빈 목록 | 전체 행 |
| `T?` | `null` | `IllegalStateException` |
| `T` | `NoSuchElementException` | `IllegalStateException` |

`WITH` 쿼리, 다른 종류의 SQL 문, 사용자 정의 결과 매핑, 스트리밍, 쓰기에는 `DatabaseClient`를 직접 사용하세요. [DatabaseClient SQL 레퍼런스](../../reference/data-access#sql)
