---
description: Query MySQL/MariaDB with Exposed and share the R2DBC transaction with vaxcer
---

# Exposed with MySQL/MariaDB

Inject `ExposedAdapter` to run Exposed queries on the same connection pool as `DatabaseClient`.

## Add dependencies

Add the `vaxcer-data-exposed` module and [configure the MySQL / MariaDB connection](./). The module includes `vaxcer-data`.

### MySQL

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

### MariaDB

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")
}
```

<!--@include: ../postgresql/exposed.md#queries-->
