---
description: Store business changes and Kafka events in one SQL transaction and relay pending events after commit
---

# Publish events from a SQL outbox to Kafka

To publish an event when you create an order, save the order and its event in the same SQL transaction with `KafkaOutbox`. If the app stops just after commit, the relay can read the pending event when it restarts. If you roll back the order, the event rolls back with it.

## Configure storage and Kafka

Add `vaxcer-data-kafka`, `vaxcer-data`, and your database's R2DBC driver. Configure the [database connection](./data/rdb/) and the [Kafka publisher](./messaging). Keep the default `acks=all` so the relay waits for acknowledgment from the in-sync replicas before deleting an event.

```kotlin
implementation("io.github.vaxcer:vaxcer-data-kafka:1.5.0")
implementation("io.github.vaxcer:vaxcer-data:1.5.0")
```

Add these statements to a database migration. They create the PostgreSQL outbox table and the `orders` table used in the example.

```sql
CREATE TABLE vaxcer_kafka_outbox (
    sequence_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id VARCHAR(36) NOT NULL UNIQUE,
    topic VARCHAR(249) NOT NULL,
    message_key BYTEA,
    payload BYTEA
);

CREATE TABLE orders (id BIGINT PRIMARY KEY);
```

On MySQL 8.0 or later and MariaDB 10.6 or later, use InnoDB tables. Change the `sequence_id` declaration to `BIGINT AUTO_INCREMENT PRIMARY KEY` and use `LONGBLOB` for both `BYTEA` columns. `KafkaOutbox` does not support SQL Server or Oracle.

The application account needs `INSERT`, `SELECT`, and `DELETE` privileges on the outbox table. The relay locks a row with `SELECT … FOR UPDATE SKIP LOCKED`. On PostgreSQL, this query also requires `UPDATE` on at least one column of the outbox table. [PostgreSQL privileges](https://www.postgresql.org/docs/current/ddl-priv.html)

## Save an event with the business change

Call `enqueue` on the same database, inside the transaction that saves the order. It fails without an active transaction and returns the event UUID on success. If you already have a UUID, pass it as `eventId`. The message key and payload are byte arrays. To send a deletion marker (tombstone) for a key, supply that key and a null payload.

```kotlin
import io.vaxcer.core.Service
import io.vaxcer.data.DatabaseClient
import io.vaxcer.data.kafka.outbox.KafkaOutbox
import java.util.UUID

@Service
class Orders(private val db: DatabaseClient, private val outbox: KafkaOutbox) {
    suspend fun create(id: Long): UUID = db.transactional {
        db.sql("INSERT INTO orders (id) VALUES (:id)").bind("id", id).execute()
        outbox.enqueue("orders.created", payload = id.toString().encodeToByteArray(), key = id.toString().encodeToByteArray())
    }
}
```

## Relay pending events

Register the outbox and a [fixed-delay worker](./background-jobs#fixed-delay-jobs). Each call to `publishPending` sends at most `limit` events and returns the number of rows removed. Call it outside the business transaction.

```kotlin
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.data.DatabaseClient
import io.vaxcer.data.kafka.outbox.KafkaOutbox
import io.vaxcer.fixedDelayWorker
import io.vaxcer.messaging.MessagePublisher
import kotlin.time.Duration.Companion.seconds

@Configuration
class OutboxConfiguration {
    @Vaxel
    fun ordersOutbox(db: DatabaseClient): KafkaOutbox = KafkaOutbox(db)

    @Vaxel
    fun ordersRelay(outbox: KafkaOutbox, publisher: MessagePublisher): ApplicationWorker =
        fixedDelayWorker("orders-outbox", interval = 1.seconds) {
            outbox.publishPending(publisher, limit = 100)
        }
}
```

The relay uses one SQL connection per delivery. It locks the row until Kafka acknowledges the message and the database commits the deletion. Concurrent relays skip rows locked by other relays, so events can arrive in a different order than you saved them, even for the same Kafka key.

## Handle failed and duplicate deliveries

If publishing fails, the relay stops the current batch. The row stays in the table for the next run. With a single relay, one row that keeps failing can delay every row behind it. Check the worker log for the failing record or a broker error. When you size the SQL pool, account for one connection per active relay. The producer delivery timeout limits how long a send can wait for Kafka.

If the app stops after Kafka accepts a message but before the database commits the deletion, the next run can send the event again. The `vaxcer-event-id` header carries the same UTF-8 UUID on every attempt. To handle an event only once, record its ID in a column with a unique constraint. Apply the consumer’s database change in the same transaction only if the ID is new.
