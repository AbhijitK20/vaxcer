---
description: Read MySQL and MariaDB JSON columns and bind query parameters with vaxcer-data
---

# Use vaxcer with MySQL or MariaDB

Add the SQL module and one R2DBC driver for your database to `build.gradle.kts`. This example uses MySQL.

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data:1.4.0-SNAPSHOT")
    runtimeOnly("io.asyncer:r2dbc-mysql:1.4.3")
}
```

For MariaDB, replace the `runtimeOnly` line with `runtimeOnly("org.mariadb:r2dbc-mariadb:1.4.2")`. Select the URL for your driver in the [MySQL and MariaDB connection guide](./).

## Read a JSON column

This example uses an `events` table with an `id BIGINT` primary key and a nullable `payload JSON` column. With named bindings, vaxcer converts `:id` to the driver's `?` marker.

```kotlin
import io.vaxcer.core.Repository
import io.vaxcer.data.DatabaseClient
import io.vaxcer.data.SqlJson

data class Event(val id: Long, val payload: SqlJson?)

@Repository
class EventRepository(private val db: DatabaseClient) {
    suspend fun find(id: Long): Event? =
        db.sql("SELECT id, payload FROM events WHERE id = :id")
            .bind("id", id).mapTo<Event>().oneOrNull()
}
```

If no row matches, `find` returns `null`. If the row has a SQL `NULL` in `payload`, `Event.payload` is `null`. A row containing the JSON literal `null` yields `SqlJson("null")`. [Table mappings](/en/reference/data-access#table-mapping) · [SQL queries](/en/reference/data-access#sql)

## Indexed binding

If your SQL already uses `?` markers, bind each value by its position in the statement.

```kotlin
suspend fun updatePayload(db: DatabaseClient, id: Long, payload: SqlJson?): Long =
    db.sql("UPDATE events SET payload = ? WHERE id = ?")
        .bindNullable(0, payload).bind(1, id).execute()
```

Number the `?` markers in statement order, starting at index `0`. Bind each position, even when two positions use the same value. `bindNullable` passes the `SqlJson` text or a SQL `NULL` to the driver. [Indexed binding](/en/reference/data-access#indexed-bindings)

## Lock a row

To read an InnoDB row and update it in the same transaction, call `forUpdate()`. Collect the rows inside the transaction.

```kotlin
import io.vaxcer.data.DatabaseClient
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

The example locks the row with `FOR UPDATE` and clears `payload` to SQL `NULL`. If no row has that ID, `single()` throws `NoSuchElementException`.

Use `forShare()` when readers need to prevent changes to a row while allowing other transactions to take a shared lock. On MySQL and MariaDB it emits `LOCK IN SHARE MODE`.
