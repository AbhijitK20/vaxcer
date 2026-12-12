---
description: Exposed로 MySQL/MariaDB의 테이블을 조회하고 같은 트랜잭션에서 vaxcer SQL 실행하기
---

# MySQL/MariaDB에서 Exposed 사용하기

`vaxcer-data-exposed` 모듈을 추가하고 [MySQL / MariaDB 연결](./)을 설정하세요. 이 모듈에는 `vaxcer-data`가 포함되어 있습니다. `ExposedAdapter`를 주입받으면 `DatabaseClient`와 같은 연결 풀에서 Exposed 쿼리를 실행할 수 있습니다.

## 의존성 추가

연결할 DB에 맞는 의존성 블록 하나를 사용하세요.

### MySQL

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data-exposed:1.4.0")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

### MariaDB

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data-exposed:1.4.0")
    runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")
}
```

<!--@include: ../postgresql/exposed.md#queries-->
