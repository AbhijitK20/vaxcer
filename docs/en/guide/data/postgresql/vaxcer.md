---
description: Read PostgreSQL JSONB columns and bind query parameters with vaxcer-data
---

# Use vaxcer with PostgreSQL

Add the SQL module and PostgreSQL R2DBC driver to `build.gradle.kts`, then [configure the PostgreSQL connection](./).

```kotlin
dependencies {
    implementation("io.github.vaxcer:vaxcer-data:1.4.0-SNAPSHOT")
    runtimeOnly("org.postgresql:r2dbc-postgresql:1.1.3.RELEASE")
}
```

## Read a JSONB column

This example uses an `events` table with an `id BIGINT` primary key and a nullable `payload JSONB` column. When you call `bind("id", id)`, vaxcer converts `:id` to the PostgreSQL marker `$1`.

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

If your SQL already uses PostgreSQL markers such as `$1` and `$2`, bind each value by index.

```kotlin
suspend fun updatePayload(db: DatabaseClient, id: Long, payload: SqlJson?): Long =
    db.sql("UPDATE events SET payload = $1::jsonb WHERE id = $2")
        .bindNullable(0, payload).bind(1, id).execute()
```

Index `0` corresponds to `$1`. Bind each number once, even if it occurs several times. An indexed `SqlJson` binds as text, so the SQL uses an explicit `::jsonb` cast. [Indexed binding](/en/reference/data-access#indexed-bindings)

## Upsert with a composite primary key {#upsert}

To store one set of notification settings per account and channel, use both IDs as the primary key. On insert, `changed_at` defaults to the start time of the transaction.

```sql
CREATE TABLE account_channel_notification (
    account_id BIGINT NOT NULL,
    channel_id BIGINT NOT NULL,
    settings   JSONB NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id, channel_id)
);
```

```kotlin
data class Notification(
    val accountId: Long,
    val channelId: Long,
    val settings: SqlJson,
    val changedAt: java.time.Instant,
)

suspend fun save(db: DatabaseClient, account: Long, channel: Long, settings: SqlJson): Notification {
    val table = db.table("account_channel_notification", primaryKey = listOf(Notification::accountId, Notification::channelId))
    return table.upsertReturning(update = listOf(Notification::settings)) {
        set(Notification::accountId, account)
        set(Notification::channelId, channel)
        set(Notification::settings, settings)
    }
}
```

A second call with the same key updates only `settings`, the column listed in `update`. The returned `changedAt` still holds its original value. To record subsequent changes, set `changed_at` in a `BEFORE UPDATE` trigger. PostgreSQL returns the row after the trigger runs.

To target another unique key, pass its properties in `conflict`. Supply an insert value with `set` for each conflict and update column. Exclude the primary key and the conflict columns from `update`. If you map JSON to a Kotlin object, the table uses the same [JSON codec](/en/reference/data-access#json) to write and read it.

## Use one PostgreSQL session across transactions {#session}

Borrow a connection for the entire operation. Pass it to both `sql` and `transactional`. For example, PostgreSQL returns the same backend PID before, inside, and after each transaction.

```kotlin
db.withConnection { session ->
    val pid = db.sql(session, "SELECT pg_backend_pid()").mapTo<Int>().one()
    repeat(2) {
        db.transactional(session) {
            check(db.sql("SELECT pg_backend_pid()").mapTo<Int>().one() == pid)
        }
        check(db.sql(session, "SELECT pg_backend_pid()").mapTo<Int>().one() == pid)
    }
}
```
