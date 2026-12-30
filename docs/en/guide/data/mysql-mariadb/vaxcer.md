---
description: Read MySQL and MariaDB JSON columns and bind query parameters with vaxcer-data
---

# vaxcer with MySQL/MariaDB

Inject `DatabaseClient` to run SQL on MySQL or MariaDB or map data classes to tables.

## Add dependencies

Add the `vaxcer-data` module and the R2DBC driver for your database, and [configure the MySQL / MariaDB connection](./).

### MySQL

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

### MariaDB

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data:1.5.0")
    runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")
}
```

## Read a JSON column

This example uses an `events` table with an `id BIGINT` primary key and a nullable `payload JSON` column.

```kotlin
import org.vaxcer.core.Repository
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.SqlJson

data class Event(val id: Long, val payload: SqlJson?)

@Repository
class EventRepository(private val db: DatabaseClient) {
    suspend fun find(id: Long): Event? =
        db.sql("SELECT id, payload FROM events WHERE id = :id")
            .bind("id", id).mapTo<Event>().oneOrNull()
}
```

If no row matches, `find` returns `null`. If `payload` is SQL `NULL`, `Event.payload` is `null`. If it is JSON `null`, the value is `SqlJson("null")`. [Table mapping](/en/reference/data-access#table-mapping) · [Queries with SQL](/en/reference/data-access#sql)

## Indexed binding

If the SQL contains `?`, bind each value by index.

```kotlin
suspend fun updatePayload(db: DatabaseClient, id: Long, payload: SqlJson?): Long =
    db.sql("UPDATE events SET payload = ? WHERE id = ?")
        .bindNullable(0, payload).bind(1, id).execute()
```

Indexes follow the order of the `?` markers in the SQL, starting at `0`. To use the same value for several `?` markers, bind it at each position. [Indexed binding](/en/reference/data-access#indexed-bindings)

## Lock a row

To read an InnoDB row and update it in the same transaction, call `forUpdate()`. Collect the rows inside the transaction.

```kotlin
import org.vaxcer.data.DatabaseClient
import kotlinx.coroutines.flow.single

suspend fun clearPayload(db: DatabaseClient, id: Long) {
    val events = db.table("events", Event::id)
    db.transactional {
        val event = events.find {
            where(Event::id, id)
            forUpdate()
        }.single()
        if (event.payload != null) events.updateById(id, Event::payload, null)
    }
}
```

The example locks the row and sets `payload` to SQL `NULL`. If no row has that ID, `single()` throws `NoSuchElementException`.

To prevent changes by other transactions but allow shared locks, use `forShare()`. [Row locks](/en/reference/data-access#row-locks)
