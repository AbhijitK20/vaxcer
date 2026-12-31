---
description: Query PostgreSQL with Komapper and share the R2DBC transaction with vaxcer
---

# Komapper with PostgreSQL

Inject `KomapperAdapter` to run Komapper queries on the same connection pool as `DatabaseClient`.

## Add dependencies

Add the `vaxcer-data-komapper` module and [configure the PostgreSQL connection](./). The module includes `vaxcer-data`.

Apply the KSP plugin in the application's `build.gradle.kts`. The Komapper processor generates a query metamodel from your entities.

```kotlin
plugins {
    id("com.google.devtools.ksp") version "2.3.16"
}
```

Then add the dependencies. The PostgreSQL dialect includes the PostgreSQL R2DBC driver.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-komapper:1.5.0")
    ksp("org.komapper:komapper-processor:7.0.0")
    runtimeOnly("org.komapper:komapper-dialect-postgresql-r2dbc:7.0.0")
}
```

<!-- #region queries -->

## Find a book by ID

This example reads the `id` and `display_name` columns of an existing `books` table and returns `null` if the book does not exist. When you declare the entity, KSP generates `Meta.catalogBook` in the same package. [Komapper entity mapping](https://www.komapper.org/docs/reference/entity-class/)

```kotlin
package example.catalog

import org.vaxcer.data.komapper.KomapperAdapter
import org.komapper.annotation.KomapperEntity
import org.komapper.annotation.KomapperId
import org.komapper.annotation.KomapperTable
import org.komapper.core.dsl.Meta
import org.komapper.core.dsl.QueryDsl

@KomapperEntity
@KomapperTable("books")
data class CatalogBook(@KomapperId val id: Long, val displayName: String)

suspend fun byId(komapper: KomapperAdapter, id: Long): CatalogBook? = komapper.transaction {
    val books = Meta.catalogBook
    runQuery(QueryDsl.from(books).where { books.id eq id }).singleOrNull()
}
```

## Share a transaction with vaxcer

Start the outer transaction with `komapper.transaction`. Inside the block, `db.sql`, `db.table`, and `db.transactional` on the same pool use Komapper's connection. Run the queries in sequence. If an exception leaves the block, Komapper rolls back the changes of both.

Add the following function to the previous file to rename a book and store its ID in `book_changes(book_id)` in the same database. Add `org.vaxcer.data.DatabaseClient` to the imports at the top of the file.

```kotlin
suspend fun rename(komapper: KomapperAdapter, db: DatabaseClient, book: CatalogBook) {
    komapper.transaction {
        runQuery(QueryDsl.update(Meta.catalogBook).single(book))
        db.sql("insert into book_changes (book_id) values (:id)").bind("id", book.id).execute()
    }
}
```

If you start `db.transactional` first and call `komapper.transaction` inside it, the call throws an exception. If you open a separate transaction through `komapper.database`, vaxcer queries do not join it.

If the call is cancelled during the commit, it waits for the commit to finish. [Cancellation and rollback](/en/reference/data-access#cancellation) · [After-commit listeners in adapter transactions](/en/reference/data-access#orm-after-commit)

## Change the adapter settings

To change the session or type mappings, pass an `R2dbcDatabaseConfig` to `KomapperAdapter(client, config)` and register it as a [Vaxel](/en/guide/di) in your application. To share transactions, the session's connection factory must be the vaxcer pool or return the same pool through R2DBC's `Wrapped`.

<!-- #endregion queries -->
