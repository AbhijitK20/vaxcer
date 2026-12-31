---
description: Store business changes and Kafka events in one SQL transaction and relay pending events after commit
---

# Publish events from a SQL outbox to Kafka

To publish a Kafka event only after a SQL transaction commits, save the business data and the event in the same transaction with `KafkaOutbox`. If the transaction rolls back, the event rolls back with it. If the app stops just after the commit, the relay publishes the pending event when it restarts.

**The same event can be published more than once.** [Identify duplicates](#handle-failed-and-duplicate-deliveries) in the consumer.

## Configure storage and Kafka

Add `vaxcer-data-kafka`, `vaxcer-data`, and your database's R2DBC driver. Configure the [database connection](./data/rdb/) and the [Kafka publisher](./messaging). Keep the default `acks=all` for the publisher. With `acks=1`, the event row can be deleted and the message lost if the leader stops before replication.

```kotlin
implementation("org.vaxcer:vaxcer-data-kafka:1.5.0")
implementation("org.vaxcer:vaxcer-data:1.5.0")
```

Add these statements to a [database migration](./data/flyway). They create the PostgreSQL outbox table and the `orders` table used in the example.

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

The app account needs `INSERT`, `SELECT`, and `DELETE` privileges on the outbox table. The relay locks rows with `SELECT … FOR UPDATE SKIP LOCKED`, so on PostgreSQL the account also needs `UPDATE` on at least one column of this table. [PostgreSQL privileges](https://www.postgresql.org/docs/current/ddl-priv.html)

## Save an event with the business change

Call `enqueue` inside the transaction that saves the order. Without an active transaction, it throws `IllegalStateException`.

```kotlin
import org.vaxcer.core.Service
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.kafka.outbox.KafkaOutbox
import java.util.UUID

@Service
class Orders(private val db: DatabaseClient, private val outbox: KafkaOutbox) {
    suspend fun create(id: Long): UUID = db.transactional {
        db.sql("INSERT INTO orders (id) VALUES (:id)").bind("id", id).execute()
        outbox.enqueue("orders.created", payload = id.toString().encodeToByteArray(), key = id.toString().encodeToByteArray())
    }
}
```

`enqueue` returns the UUID of the event. If you already have a UUID, pass it as `eventId`. To send a deletion marker (tombstone) for a key, supply that key and a `null` payload.

## Relay pending events

Register the outbox and a [fixed-delay worker](./background-jobs#fixed-delay-jobs). The worker publishes pending events with a delay of 1 second between runs. Each call to `publishPending` publishes at most `limit` events and returns the number of rows deleted. Call it outside a transaction.

```kotlin
import org.vaxcer.core.ApplicationWorker
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.kafka.outbox.KafkaOutbox
import org.vaxcer.fixedDelayWorker
import org.vaxcer.messaging.MessagePublisher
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

The relay publishes one event at a time. It locks the row and uses one SQL connection until Kafka acknowledges the message and the row deletion commits. When you size the connection pool, add one connection for each active relay.

### Event order

Each app instance runs its own relay. Concurrent relays skip rows that other relays locked, so events can arrive in a different order than you saved them, even for the same key. To let only one relay publish at a time, set [`lock`](./background-jobs#job-lock) on `fixedDelayWorker`.

Even a single relay skips events that are not committed yet. Events from concurrent transactions can therefore be published in a different order than they were saved.

## Handle failed and duplicate deliveries

If publishing fails, the relay logs the error and stops the current run. The row stays in the table, and the next run publishes it again. The number of retries is not limited. If one event keeps failing, the events behind it are not published either, so check the worker log for the cause.

To change how long a send waits for Kafka, set `"delivery.timeout.ms"` in [`producer-properties`](./messaging#kafka-client-settings). The Kafka default is 2 minutes.

If the app stops after Kafka accepts a message but before the row deletion commits, the next run sends the event again. The `vaxcer-event-id` header of the repeated message has the same UUID as a UTF-8 string. In the consumer, record this ID in a column with a unique constraint. Change the business data in the same transaction only if the ID is new.
