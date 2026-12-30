---
description: Connect to PostgreSQL, MySQL, MariaDB, H2, SQL Server, or Oracle and choose a SQL API for your application
---

# Relational databases (RDB)

Choose the database and the query API for your application.

## Connections and query APIs {#connect-to-a-database}

Follow a database name for its connection settings, or an API in the same row for dependencies and query examples.

| <span id="external-orms">Database</span> | vaxcer | <span id="exposed">Exposed</span> | <span id="komapper">Komapper</span> |
| --- | --- | --- | --- |
| [PostgreSQL](../postgresql/) | [SQL and table mapping](../postgresql/vaxcer) | [Table DSL](../postgresql/exposed) | [KSP entity mapping](../postgresql/komapper) |
| [MySQL / MariaDB](../mysql-mariadb/) | [SQL and table mapping](../mysql-mariadb/vaxcer) | [Table DSL](../mysql-mariadb/exposed) | [KSP entity mapping](../mysql-mariadb/komapper) |
| [H2](../h2) | [SQL and table mapping](../h2#vaxcer) | [Table DSL](../h2#exposed) | [KSP entity mapping](../h2#komapper) |
| [SQL Server](../sqlserver) | [SQL and table mapping](../sqlserver#vaxcer) | [Table DSL](../sqlserver#exposed) | [KSP entity mapping](../sqlserver#komapper) |
| [Oracle](../oracle) | [SQL and table mapping](../oracle#vaxcer) | [Table DSL](../oracle#exposed) | [KSP entity mapping](../oracle#komapper) |

- To apply schema changes before the server starts, set up [Flyway migrations](../flyway).
- To declare queries on a Kotlin interface and generate the implementation, use [SQL repositories](../sql-repositories).

## Start without a database {#local-startup}

To run the application locally without a database, use one of the following two methods.

### Replace the SQL components in a local profile

Without `vaxcer.data.datasource.url`, vaxcer does not register `Database` or `DatabaseClient`. If a component still requires one of them, the application does not start, and the error message names the missing configuration key. Use [`@Profile`](../../di#conditional-vaxels) to exclude every component that depends on SQL, or provide a local implementation.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.core.Profile
import org.vaxcer.data.DatabaseClient

interface BookStore {
    suspend fun titles(): List<String>
}

@Component
@Profile("!local")
class SqlBookStore(private val db: DatabaseClient) : BookStore {
    override suspend fun titles() = db.sql("SELECT title FROM books").map { it.get<String>("title") }.list()
}

@Component
@Profile("local")
class InMemoryBookStore : BookStore {
    override suspend fun titles() = listOf("Local book")
}
```

A profile file cannot remove a key that `profile.toml` sets. Put the datasource settings in the profile files that use a database, such as `profile-prod.toml`. Then start the application with `VAXCER_PROFILES_ACTIVE=local`.

### Keep the URL and skip the connection check

To start while the database is unreachable, set `fail-fast` to `false`. SQL calls fail until the database responds.

```toml
[vaxcer.data.datasource]
url = "r2dbc:postgresql://localhost:5432/app"
fail-fast = false
```

| Path | Response while the database is unreachable |
| --- | --- |
| `/health/live` | 200 |
| `/health/ready` | 503. If [`readiness-include`](../../health#select-the-readiness-checks) lists only other checks and not `database`, the database check does not affect readiness. |
| `/health` | 503 |

Keep the default `true` in deployments that require SQL. Even with `fail-fast = false`, the application does not start in the following cases.

- The URL is invalid.
- The database is unreachable and [Flyway migrations](../flyway) are on.
- The database is unreachable and application code runs SQL during startup.

## vaxcer-data API

For table mapping, SQL, and transactions with `DatabaseClient`, see the [vaxcer-data API](../../../reference/data-access).
