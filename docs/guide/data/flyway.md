---
description: HTTP 포트를 열거나 워커를 시작하기 전에 Flyway로 SQL 마이그레이션 적용하기
---

# Flyway 마이그레이션

`vaxcer-data-flyway`로 앱을 시작할 때 SQL 마이그레이션을 적용하세요. `runVaxcer`는 아직 적용하지 않은 마이그레이션을 실행한 뒤 HTTP 포트를 열고 Kafka 소비자 같은 워커를 시작합니다. 마이그레이션이 실패하면 앱이 시작되지 않습니다.

## 의존성 추가

Flyway는 JDBC로 마이그레이션을 실행하므로 R2DBC 드라이버와 별도로 JDBC 드라이버가 필요합니다. [PostgreSQL](./postgresql/)을 사용하면 `build.gradle.kts`에 다음 의존성을 추가하세요.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-flyway:1.5.0")
    runtimeOnly("org.flywaydb:flyway-database-postgresql:13.14.0")
    runtimeOnly("org.postgresql:postgresql:42.7.15")
}
```

다른 데이터베이스를 사용하면 두 `runtimeOnly` 의존성을 다음과 같이 바꾸세요.

| 데이터베이스 | Flyway 모듈 | JDBC 드라이버 |
| --- | --- | --- |
| [MySQL](./mysql-mariadb/) | `org.flywaydb:flyway-mysql:13.14.0` | `com.mysql:mysql-connector-j:26.10.0` |
| [MariaDB](./mysql-mariadb/) | `org.flywaydb:flyway-mysql:13.14.0` | `org.mariadb.jdbc:mariadb-java-client:4.0.0` |

[H2](./h2#flyway), [SQL Server](./sqlserver#flyway), [Oracle](./oracle#flyway)의 의존성은 각 가이드에서 확인하세요.

## 마이그레이션 스크립트 작성 {#migration-script}

첫 마이그레이션을 `src/main/resources/db/migration/V1__create_project_roles.sql`에 저장하세요. 예제의 SQL은 [복합 키 예제](../../reference/data-access#writes)에서 사용할 테이블을 만듭니다.

PostgreSQL, MySQL, MariaDB, H2, SQL Server에서는 다음 SQL을 사용하세요.

```sql
CREATE TABLE project_roles (
    project_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    description VARCHAR(255),
    PRIMARY KEY (project_id, name)
);
```

### Oracle {#oracle}

Oracle에서는 다음 SQL을 사용하세요.

```sql
CREATE TABLE project_roles (
    project_id NUMBER(19,0) NOT NULL,
    name VARCHAR2(64 CHAR) NOT NULL,
    description VARCHAR2(255 CHAR),
    PRIMARY KEY (project_id, name)
);
```

## 마이그레이션 켜기 {#마이그레이션-활성화}

`profile.toml`에 다음을 추가하세요.

```toml
[vaxcer.data.flyway]
enabled = true
```

데이터소스를 설정했다면 Flyway는 기본으로 그 URL과 계정으로 접속합니다. [H2의 `options`](./h2#flyway)는 JDBC URL에도 적용됩니다.

다른 데이터베이스의 데이터소스 URL에 드라이버 옵션, TLS, 장애 조치 호스트가 있으면 `vaxcer.data.flyway.jdbc-url`에 JDBC 형식의 URL을 지정하세요. 지정하지 않으면 앱이 시작되지 않습니다.

데이터소스가 없는 마이그레이션 전용 앱에서는 `[vaxcer.data.flyway]`에 `jdbc-url`을 지정하세요. 인증이 필요하면 같은 설정에 `username`과 `password`를 추가하세요. 마이그레이션을 적용할 스키마는 `default-schema`로 지정하세요. [Flyway 설정 레퍼런스](../../reference/configuration#data-flyway)
