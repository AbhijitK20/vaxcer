---
description: vaxcer, Exposed, Komapper를 SQL Server에 연결하고 다른 데이터베이스와 다른 점 확인하기
---

# SQL Server

vaxcer, Exposed, Komapper 중 하나를 골라 SQL Server에 연결하세요. 이 가이드의 예제는 로컬 SQL Server의 `app` 데이터베이스에 연결합니다.

## 연결 설정 {#connection}

사용할 API의 의존성을 `build.gradle.kts`에 추가하고 `src/main/resources/profile.toml`에 접속 정보를 지정하세요.

```toml
[vaxcer.data.datasource]
url = "r2dbc:sqlserver://localhost:1433/app"
username = "app"
password = "${DB_PASSWORD}"
```

앱을 시작하기 전에 `DB_PASSWORD` 환경 변수에 `app` 계정의 비밀번호를 설정하세요. URL의 `sqlserver` 대신 `mssql`을 쓸 수도 있습니다.

URL을 지정하면 `Database`와 `DatabaseClient`를 주입받을 수 있습니다. 기본으로 앱은 시작할 때 데이터베이스 연결을 확인하고, 연결할 수 없으면 시작하지 않습니다. 이 확인을 건너뛰려면 `vaxcer.data.datasource.fail-fast`를 `false`로 설정하세요. [데이터베이스 없이 시작하기](./rdb/#local-startup) · [연결 풀 설정](/reference/configuration#data-datasource)

## vaxcer {#vaxcer}

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("io.r2dbc:r2dbc-mssql:1.0.7.RELEASE")
}
```

[테이블 매핑](/reference/data-access#table-mapping) · [SQL로 조회](/reference/data-access#sql)

## Exposed {#exposed}

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("io.r2dbc:r2dbc-mssql:1.0.7.RELEASE")
}
```

[`ExposedAdapter`로 조회하고 트랜잭션 공유하기](./postgresql/exposed#책-제목-조회)

## Komapper {#komapper}

SQL Server 방언은 SQL Server R2DBC 드라이버를 함께 가져옵니다.

```kotlin
plugins {
    id("com.google.devtools.ksp") version "2.3.16"
}

dependencies {
    implementation("org.vaxcer:vaxcer-data-komapper:1.5.0")
    ksp("org.komapper:komapper-processor:7.0.0")
    runtimeOnly("org.komapper:komapper-dialect-sqlserver-r2dbc:7.0.0")
}
```

[`KomapperAdapter`로 조회하고 트랜잭션 공유하기](./postgresql/komapper#id로-책-조회)

## Flyway 마이그레이션 {#flyway}

vaxcer의 Flyway 모듈과 `flyway-sqlserver`, SQL Server JDBC 드라이버를 추가하세요.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-flyway:1.5.0")
    runtimeOnly("org.flywaydb:flyway-sqlserver:13.14.0")
    runtimeOnly("com.microsoft.sqlserver:mssql-jdbc:13.6.3.jre11")
}
```

`profile.toml`에서 마이그레이션을 켜세요.

```toml
[vaxcer.data.flyway]
enabled = true
```

Flyway는 데이터소스 URL의 서버와 데이터베이스에 연결합니다. Flyway에 별도 계정을 사용하면 데이터소스 URL에 데이터베이스 이름을 지정해야 합니다.

JDBC 드라이버는 서버 인증서를 검증합니다. 로컬 서버가 자체 서명 인증서를 사용하면 `[vaxcer.data.flyway]`에 `jdbc-url = "jdbc:sqlserver://localhost:1433;databaseName=app;trustServerCertificate=true"`를 추가하세요. 운영 환경에서는 이 옵션을 사용하지 마세요.

[마이그레이션 스크립트 작성](./flyway#migration-script)

## SQL Server에서 다른 점 {#differences}

- `forUpdate`로 잠근 행도 다른 트랜잭션이 공유 잠금으로 읽을 수 있습니다. [데이터베이스별 잠금](/reference/data-access#database-support)
- `transactional(readOnly = true)` 안에서도 데이터를 변경할 수 있습니다. 드라이버가 읽기 전용 설정을 무시합니다.
- `insert(entity)`는 `OUTPUT` 절로 생성 키를 받습니다. SQL Server는 `INSERT` 트리거가 있는 테이블에서 이 문장을 거부합니다. 이런 테이블의 키가 `IDENTITY` 열이면 `INSERT` SQL을 작성하고 `executeReturningKey`를 호출하세요.
- `IDENTITY` 열에 직접 정한 값을 넣으려면 같은 세션에서 해당 테이블의 `IDENTITY_INSERT`를 켜세요.
- 드라이버는 `Instant`를 바인딩하지 못합니다. 저장할 모델에는 `OffsetDateTime`을 사용하세요. `DATETIMEOFFSET`을 `Instant`로 읽을 수는 있습니다.
- 드라이버는 `@@VERSION` 같은 함수를 파라미터로 읽습니다. 한 문장에서 바인딩 파라미터와 함께 쓰지 마세요.
- `whereJsonText`와 `upsertReturning`을 호출하면 예외가 발생합니다. SQL에서 `JSON_VALUE`나 `MERGE`를 사용하세요.
