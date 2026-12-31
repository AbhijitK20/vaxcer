---
description: Connect vaxcer, Exposed, or Komapper to Oracle and check the differences from other databases
---

# Oracle

Choose vaxcer, Exposed, or Komapper and connect it to Oracle. The examples in this guide connect to the `FREEPDB1` service on a local Oracle server.

## Configure the connection {#connection}

Add the dependencies for your chosen API to `build.gradle.kts`, and set the connection details in `src/main/resources/profile.toml`.

```toml
[vaxcer.data.datasource]
url = "r2dbc:oracle://localhost:1521/FREEPDB1"
username = "app"
password = "${DB_PASSWORD}"
```

Before you start the application, set the `DB_PASSWORD` environment variable to the password of the `app` account. The last part of the URL is the service name, not the SID.

With the URL set, you can inject `Database` and `DatabaseClient`. By default, the application checks the database connection at startup and does not start if it cannot connect. To skip this check, set `vaxcer.data.datasource.fail-fast` to `false`. [Start without a database](./rdb/#local-startup) · [Connection pool settings](/en/reference/configuration#data-datasource)

## vaxcer {#vaxcer}

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("com.oracle.database.r2dbc:oracle-r2dbc:1.3.0")
}
```

[Table mapping](/en/reference/data-access#table-mapping) · [Queries with SQL](/en/reference/data-access#sql)

## Exposed {#exposed}

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("com.oracle.database.r2dbc:oracle-r2dbc:1.3.0")
}
```

[Run queries and share a transaction with `ExposedAdapter`](./postgresql/exposed#read-book-titles)

## Komapper {#komapper}

The Oracle dialect includes the Oracle R2DBC driver.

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

[Run queries and share a transaction with `KomapperAdapter`](./postgresql/komapper#find-a-book-by-id)

## Run Flyway migrations {#flyway}

Add the vaxcer Flyway module, `flyway-database-oracle`, and the Oracle JDBC driver.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-flyway:1.5.0")
    runtimeOnly("org.flywaydb:flyway-database-oracle:13.14.0")
    runtimeOnly("com.oracle.database.jdbc:ojdbc11:23.6.0.24.10")
}
```

Turn on migrations in `profile.toml`.

```toml
[vaxcer.data.flyway]
enabled = true
```

Flyway connects to the server and service in the datasource URL.

[Write a migration script for Oracle](./flyway#oracle)

## Oracle differences {#differences}

- Table mappings convert names to uppercase. A mapping cannot reach a table created with a quoted lowercase or mixed-case name.
- Oracle stores an empty string as `NULL`. Mapping that column to a non-null `String` fails, and an equality condition on `""` matches no rows.
- `forUpdate` together with `limit`, `slice`, or `page` throws an exception.
- The only isolation levels are `READ_COMMITTED` and `SERIALIZABLE`. The driver throws an exception if you combine `readOnly = true` with `READ_COMMITTED`.
- The driver cannot bind `Instant` or `UUID`. Use `OffsetDateTime`, and store a UUID as a string.
- `forShare`, `whereJsonText`, and `upsertReturning` throw an exception. Use `forUpdate`, `JSON_VALUE`, or `MERGE`.
