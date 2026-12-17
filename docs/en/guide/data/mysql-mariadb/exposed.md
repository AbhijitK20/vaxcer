---
description: Query MySQL/MariaDB with Exposed and share the R2DBC transaction with vaxcer
---

# Exposed with MySQL/MariaDB

Add `vaxcer-data-exposed` and [configure the MySQL / MariaDB connection](./). The module includes `vaxcer-data`. You can inject `ExposedAdapter` to run Exposed queries on the same pool as `DatabaseClient`.

## Add dependencies

Use the dependency block for your database.

### MySQL

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.4.1")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

### MariaDB

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.4.1")
    runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")
}
```

<!--@include: ../postgresql/exposed.md#queries-->
