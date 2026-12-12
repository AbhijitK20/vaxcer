---
description: Connect vaxcer, Exposed, or Komapper to Oracle and check the differences from other databases
---

# Oracle

Oracle support requires `vaxcer-data` 1.5.0 or later. To run the examples from source, [include your local vaxcer checkout in the Gradle build](../getting-started#build-from-source).

## Configure the connection {#connection}

Add the dependencies for one of the APIs below. Set the connection in `src/main/resources/application.toml`.

```toml
[vaxcer.data.datasource]
url = "r2dbc:oracle://localhost:1521/FREEPDB1"
username = "app"
password = "${DB_PASSWORD}"
```

The last part of the URL is the service name, not the SID. Set the `DB_PASSWORD` environment variable before you start the application. [Pool and connection settings](/en/reference/configuration#data-datasource)

## vaxcer {#vaxcer}

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("com.oracle.database.r2dbc:oracle-r2dbc:1.3.0")
}
```

Use the same `DatabaseClient` API as on other databases. [Table mappings](/en/reference/data-access#table-mapping) · [SQL queries](/en/reference/data-access#sql)

## Exposed {#exposed}

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("com.oracle.database.r2dbc:oracle-r2dbc:1.3.0")
}
```

[Run queries and share a transaction with `ExposedAdapter`](./postgresql/exposed)

## Komapper {#komapper}

The Oracle dialect includes the R2DBC driver.

```kotlin
plugins {
    id("com.google.devtools.ksp") version "2.3.15"
}

dependencies {
    implementation("io.github.vaxcer:vaxcer-data-komapper:1.5.0")
    ksp("org.komapper:komapper-processor:7.0.0")
    runtimeOnly("org.komapper:komapper-dialect-oracle-r2dbc:7.0.0")
}
```

[Run queries and share a transaction with `KomapperAdapter`](./postgresql/komapper)

## Run Flyway migrations {#flyway}

Add the Flyway module and the JDBC driver. Set the JDBC URL yourself, because vaxcer does not derive it from this datasource URL.

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data-flyway:1.5.0")
    runtimeOnly("org.flywaydb:flyway-database-oracle:13.14.0")
    runtimeOnly("com.oracle.database.jdbc:ojdbc11:23.6.0.24.10")
}
```

```toml
[vaxcer.data.flyway]
enabled = true
jdbc-url = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
```

To run the [first migration example](./flyway#migration-script) on Oracle, declare the `project_id` column of `project_roles` as `NUMBER(19,0) NOT NULL`.

## Oracle behavior {#differences}

- Table mappings convert names to uppercase, as Oracle does for unquoted names. A mapping cannot reach a table created with a quoted lowercase or mixed-case name.
- Oracle stores an empty string as `NULL`. Mapping that column to a non-null `String` fails, and an equality condition on `""` matches no rows.
- Oracle rejects a page with row locks. `forUpdate` together with `limit` throws an exception.
- The driver cannot bind `Instant` or `UUID`. Use `OffsetDateTime`, and store a UUID as a string.
- `forShare`, `whereJsonText`, and `upsertReturning` throw an exception. Use `forUpdate`, `JSON_VALUE`, or `MERGE`.
