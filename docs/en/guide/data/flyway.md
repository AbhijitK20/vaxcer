---
description: Apply SQL migration scripts before the application opens its HTTP port or starts workers
---

# Flyway migrations

Use `vaxcer-data-flyway` to apply SQL migrations when the application starts. `runVaxcer` runs the pending migrations, then opens the HTTP port and starts workers such as Kafka consumers. If a migration fails, the application does not start.

## Add the dependencies

Flyway runs migrations over JDBC, so it needs a JDBC driver in addition to the R2DBC driver. For [PostgreSQL](./postgresql/), add these dependencies to `build.gradle.kts`.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-flyway:1.5.0")
    runtimeOnly("org.flywaydb:flyway-database-postgresql:13.14.0")
    runtimeOnly("org.postgresql:postgresql:42.7.15")
}
```

For another database, replace the two `runtimeOnly` dependencies as follows.

| Database | Flyway module | JDBC driver |
| --- | --- | --- |
| [MySQL](./mysql-mariadb/) | `org.flywaydb:flyway-mysql:13.14.0` | `com.mysql:mysql-connector-j:26.10.0` |
| [MariaDB](./mysql-mariadb/) | `org.flywaydb:flyway-mysql:13.14.0` | `org.mariadb.jdbc:mariadb-java-client:4.0.0` |

For [H2](./h2#flyway), [SQL Server](./sqlserver#flyway), and [Oracle](./oracle#flyway), see the dependencies in each guide.

## Write a migration script {#migration-script}

Save the first migration as `src/main/resources/db/migration/V1__create_project_roles.sql`. The example SQL creates the table used in the [composite key example](../../reference/data-access#writes).

Use this SQL for PostgreSQL, MySQL, MariaDB, H2, and SQL Server.

```sql
CREATE TABLE project_roles (
    project_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    description VARCHAR(255),
    PRIMARY KEY (project_id, name)
);
```

### Oracle {#oracle}

Use this SQL for Oracle.

```sql
CREATE TABLE project_roles (
    project_id NUMBER(19,0) NOT NULL,
    name VARCHAR2(64 CHAR) NOT NULL,
    description VARCHAR2(255 CHAR),
    PRIMARY KEY (project_id, name)
);
```

## Turn on migrations {#enable-migrations}

Add this setting to `profile.toml`.

```toml
[vaxcer.data.flyway]
enabled = true
```

If a datasource is configured, Flyway connects with its URL and credentials by default. The [`options` of H2](./h2#flyway) also apply to the JDBC URL.

If the datasource URL of another database contains driver options, TLS, or failover hosts, set `vaxcer.data.flyway.jdbc-url` to a URL in JDBC format. Without it, the application does not start.

In a migration-only application without a datasource, set `jdbc-url` under `[vaxcer.data.flyway]`. If the database requires credentials, add `username` and `password` to the same section. To select the schema for migrations, set `default-schema`. [Flyway configuration reference](../../reference/configuration#data-flyway)
