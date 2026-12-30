---
description: Query PostgreSQL with Exposed and share the R2DBC transaction with vaxcer
---

# Exposed with PostgreSQL

Inject `ExposedAdapter` to run Exposed queries on the same connection pool as `DatabaseClient`.

## Add dependencies

Add the `vaxcer-data-exposed` module and [configure the PostgreSQL connection](./). The module includes `vaxcer-data`.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-exposed:1.5.0")
    runtimeOnly("org.postgresql:r2dbc-postgresql:1.1.3.RELEASE")
}
```

<!-- #region queries -->

## Read book titles

This example reads the `display_name` column of an existing `books` table. Declare the table as an Exposed `Table`, and run the query inside `exposed.transaction`.

```kotlin
import org.vaxcer.data.exposed.ExposedAdapter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.r2dbc.selectAll

object Books : Table("books") {
    val title = varchar("display_name", 200)
}

suspend fun titles(exposed: ExposedAdapter): List<String> = exposed.transaction {
    Books.selectAll().map { it[Books.title] }.toList()
}
```

## Share a transaction with vaxcer

Start the outer transaction with `exposed.transaction`. Inside the block, `db.sql`, `db.table`, and `db.transactional` on the same pool use Exposed's connection. Run the queries in sequence. If an exception leaves the block, Exposed rolls back the changes of both.

This example stores the number of books in `book_counts(total)` in the same database.

```kotlin
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.exposed.ExposedAdapter
import org.jetbrains.exposed.v1.r2dbc.selectAll

suspend fun recordBookCount(exposed: ExposedAdapter, db: DatabaseClient) {
    exposed.transaction {
        val count = Books.selectAll().count()
        db.sql("insert into book_counts (total) values (:total)").bind("total", count).execute()
    }
}
```

If you start `db.transactional` first and call `exposed.transaction` inside it, the call throws an exception. If you open a separate transaction through `exposed.database`, vaxcer queries do not join it.

If the call is cancelled during the commit, the outcome of the commit is unknown. [Cancellation and rollback](/en/reference/data-access#cancellation) · [After-commit listeners in adapter transactions](/en/reference/data-access#orm-after-commit)

## Change the adapter settings

The adapter tries each transaction once. To change the isolation level, register `ExposedAdapter(client) { defaultR2dbcIsolationLevel = IsolationLevel.READ_COMMITTED }` as a [Vaxel](/en/guide/di) in your application. Import `IsolationLevel` from `io.r2dbc.spi`. [Exposed R2DBC connections](https://www.jetbrains.com/help/exposed/working-with-connectionfactory.html)

<!-- #endregion queries -->
