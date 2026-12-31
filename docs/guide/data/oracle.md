---
description: vaxcer, Exposed, Komapper를 Oracle에 연결하고 다른 데이터베이스와 다른 점 확인하기
---

# Oracle

vaxcer, Exposed, Komapper 중 하나를 골라 Oracle에 연결하세요. 이 가이드의 예제는 로컬 Oracle의 `FREEPDB1` 서비스에 연결합니다.

## 연결 설정 {#connection}

사용할 API의 의존성을 `build.gradle.kts`에 추가하고 `src/main/resources/profile.toml`에 접속 정보를 지정하세요.

```toml
[vaxcer.data.datasource]
url = "r2dbc:oracle://localhost:1521/FREEPDB1"
username = "app"
password = "${DB_PASSWORD}"
```

앱을 시작하기 전에 `DB_PASSWORD` 환경 변수에 `app` 계정의 비밀번호를 설정하세요. URL의 마지막 부분에는 SID가 아니라 서비스 이름을 씁니다.

URL을 지정하면 `Database`와 `DatabaseClient`를 주입받을 수 있습니다. 기본으로 앱은 시작할 때 데이터베이스 연결을 확인하고, 연결할 수 없으면 시작하지 않습니다. 이 확인을 건너뛰려면 `vaxcer.data.datasource.fail-fast`를 `false`로 설정하세요. [데이터베이스 없이 시작하기](./rdb/#local-startup) · [연결 풀 설정](/reference/configuration#data-datasource)

## vaxcer {#vaxcer}

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("com.oracle.database.r2dbc:oracle-r2dbc:1.3.0")
}
```

[테이블 매핑](/reference/data-access#table-mapping) · [SQL로 조회](/reference/data-access#sql)

## Exposed {#exposed}

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("com.oracle.database.r2dbc:oracle-r2dbc:1.3.0")
}
```

[`ExposedAdapter`로 조회하고 트랜잭션 공유하기](./postgresql/exposed#책-제목-조회)

## Komapper {#komapper}

Oracle 방언은 Oracle R2DBC 드라이버를 함께 가져옵니다.

```kotlin
plugins {
    id("com.google.devtools.ksp") version "2.3.16"
}

dependencies {
    implementation("org.vaxcer:vaxcer-data-komapper:1.5.0")
    ksp("org.komapper:komapper-processor:7.0.0")
    runtimeOnly("org.komapper:komapper-dialect-oracle-r2dbc:7.0.0")
}
```

[`KomapperAdapter`로 조회하고 트랜잭션 공유하기](./postgresql/komapper#id로-책-조회)

## Flyway 마이그레이션 {#flyway}

vaxcer의 Flyway 모듈과 `flyway-database-oracle`, Oracle JDBC 드라이버를 추가하세요.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-flyway:1.5.0")
    runtimeOnly("org.flywaydb:flyway-database-oracle:13.14.0")
    runtimeOnly("com.oracle.database.jdbc:ojdbc11:23.6.0.24.10")
}
```

`profile.toml`에서 마이그레이션을 켜세요.

```toml
[vaxcer.data.flyway]
enabled = true
```

Flyway는 데이터소스 URL의 서버와 서비스에 연결합니다.

[Oracle용 마이그레이션 스크립트 작성](./flyway#oracle)

## Oracle에서 다른 점 {#differences}

- 테이블 매핑은 이름을 대문자로 바꿉니다. 소문자나 대소문자가 섞인 이름을 인용해 만든 테이블에는 매핑할 수 없습니다.
- Oracle은 빈 문자열을 `NULL`로 저장합니다. 그 열을 `null`을 허용하지 않는 `String`에 매핑하면 실패하고, `""`와 같은지 비교하는 조건은 어떤 행과도 일치하지 않습니다.
- `forUpdate`를 `limit`, `slice`, `page`와 함께 쓰면 예외가 발생합니다.
- 격리 수준은 `READ_COMMITTED`와 `SERIALIZABLE`만 지정할 수 있습니다. `readOnly = true`와 `READ_COMMITTED`를 함께 지정하면 드라이버가 예외를 일으킵니다.
- 드라이버는 `Instant`와 `UUID`를 바인딩하지 못합니다. `OffsetDateTime`을 사용하고 UUID는 문자열로 저장하세요.
- `forShare`, `whereJsonText`, `upsertReturning`을 호출하면 예외가 발생합니다. `forUpdate`, `JSON_VALUE`, `MERGE`를 사용하세요.
