---
description: Update a SQL read model from Kafka events and resume from each partition's checkpoint
---

# Update a SQL read model from Kafka {#kafka-sql-projection}

Use `SqlKafkaProjection` to update a SQL read model table from Kafka events. It stores the table changes and the next offset in one database transaction. If the app stops just after adding a sale, it does not add the amount of the same record again after a restart.

## Dependencies and tables

Add `vaxcer-data-kafka`, `vaxcer-data`, and the R2DBC driver for your database. Set `vaxcer.data.kafka.bootstrap-servers` to your broker addresses and `vaxcer.data.datasource.url` to the database URL for the read model. [Kafka messaging](./messaging) · [Databases](./data/rdb/)

Before you start the app, create the following checkpoint table with a [database migration](./data/flyway). This DDL is for PostgreSQL.

```sql
CREATE TABLE vaxcer_projection_checkpoint (
    projection_name    VARCHAR(128) NOT NULL,
    projection_version INTEGER      NOT NULL,
    topic              VARCHAR(249) NOT NULL,
    partition_id       INTEGER      NOT NULL,
    owner_id           VARCHAR(36)  NOT NULL,
    topic_id           VARCHAR(22),
    next_offset        BIGINT,
    PRIMARY KEY (projection_name, projection_version, topic, partition_id)
);
```

On MySQL or MariaDB, add `ENGINE=InnoDB DEFAULT CHARACTER SET ascii COLLATE ascii_bin` after the closing parenthesis. Kafka topic names are case-sensitive, so the table needs a case-sensitive collation. The read model table must also support transactions, as InnoDB does. `SqlKafkaProjection` does not support H2, SQL Server, or Oracle.

## Aggregate sales by store

This example builds a sales total for each store from the events on the `sales` topic. The message key is the store ID, and the value contains the bytes of a whole-number amount written as a decimal string. First, create the read model table on PostgreSQL.

```sql
CREATE TABLE store_sales_v1 (
    store_id VARCHAR(128) PRIMARY KEY,
    amount BIGINT NOT NULL
);
```

Register a `SqlKafkaProjection` as a Vaxel. For each record, the function adds the amount to the store total.

```kotlin
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.kafka.projection.SqlKafkaProjection

@Configuration
class SalesConfiguration {
    @Vaxel
    fun storeSales(database: DatabaseClient) =
        SqlKafkaProjection(name = "store-sales", topic = "sales", database = database) { db, record ->
            val store = requireNotNull(record.key()).decodeToString()
            val amount = requireNotNull(record.value()).decodeToString().toLong()
            db.sql("""
                INSERT INTO store_sales_v1 (store_id, amount) VALUES (:store, :amount)
                ON CONFLICT (store_id) DO UPDATE SET amount = store_sales_v1.amount + EXCLUDED.amount
            """).bind("store", store).bind("amount", amount).execute()
        }
}
```

The `DatabaseClient` passed to the function takes part in the current transaction. Finish all writes with this client in the same coroutine. An exception rolls back the read model changes and the offset together, and the consumer [retries the same record without a limit](./messaging#failures-and-retries). To keep a malformed record from blocking the partition, filter it out in the function.

## Resume after partition assignment

All instances that update the same read model must use the same projection name and version. Without a checkpoint, the projection reads from the first record that remains in Kafka. With a checkpoint, it starts at the next offset stored in the database. If the previous consumer tries to write after a new consumer takes over the partition, the ownership check in the database rejects the write.

If Kafka has already deleted the record at the stored offset, the subscription stops. In this case, [rebuild a new version](#rebuild-a-projection).

By default, the Kafka group name is `vaxcer.projection.<name>.v<version>`. In this example, it is `vaxcer.projection.store-sales.v1`. To set your own name, pass the same value to the constructor on every instance, for example `group = "sales-reporting"`. Before you change the group, stop the instances of the old group. Checkpoints do not contain the group name, so two running groups take partition ownership from each other and keep reconnecting.

By default, offsets are stored only in the database. To use Kafka group lag monitoring, set `commitOffsetsToKafka = true` in the constructor. The projection then also commits the next offset to Kafka after each successful database transaction. If the Kafka commit fails, the database transaction remains, and the consumer reconnects and resumes from the position in the database.

Use `rebalanceListener` to set callbacks for partition assignment and revocation. [Partition callbacks](./messaging#partition-lifecycle)

## Detect a recreated topic

If you delete a topic and recreate it under the same name, the offsets in the old checkpoints point to different records. To avoid resuming in this state, set `verifyTopicId = true` in the `SqlKafkaProjection` constructor. The default is `false`.

With the check on, the projection compares the broker's topic ID with the `topic_id` of the checkpoint when a partition is assigned. If the ID is different, or the `topic_id` of an existing row is empty, the subscription stops without changing the checkpoint. The [`SubscriptionStoppedObserver`](./messaging#subscription-stopped) receives a `ProjectionTopicIdMismatchException` with the partition, the stored ID, and the broker ID.

Grant the consumer account `DESCRIBE` access to the topic. The broker must return a topic ID. [Kafka ACLs](https://kafka.apache.org/44/security/authorization-and-acls/)

### Turn on the check for an existing projection

Checkpoints that were created with the check off have no topic ID. Migrate them in this order.

1. Stop all instances that use this projection. If the checkpoint table has no `topic_id` column, run `ALTER TABLE vaxcer_projection_checkpoint ADD COLUMN topic_id VARCHAR(22)`.
2. Find out which topic ID the stored offsets came from. The topic name and the offset range are not enough to tell. If you cannot find the ID, or the topic was recreated, [rebuild a new version](#rebuild-a-projection) or restore a backup with a matching topic ID.
3. Write the ID to the rows of that projection version and its partitions. Use Kafka's 22-character, case-sensitive format.
4. Start all instances with `verifyTopicId = true`.

### Compare checkpoints with broker offsets

To check how far the projection is behind, call [`KafkaTopicInspector.inspect(topic)`](./messaging#topic-state). First check that the `topic_id` of the checkpoint is equal to `topicId.toString()` in the result. Then compare `next_offset` with `endOffsetExclusive` for the same partition. The default isolation level is `READ_COMMITTED`, the same as the projection.

## Rebuild a projection

If you change how records are processed, or a checkpoint is no longer usable, build a new version of the read model from the start.

1. Create an empty read model table, such as `store_sales_v2`.
2. Configure a projection with `version = 2` to write to the new table. If you only raise the version and keep the existing totals table, the same sales are added again.
3. When the new version catches up with the old model, switch reads to the new table.

A rebuild reads only the events that remain in Kafka. If retention, compaction, or topic recreation has removed the history, you need a snapshot or a backup.

The guarantee that a record is applied once covers only the changes that the function writes to the same database.

- If the same business event is published to Kafka twice, it has two offsets and is applied twice. Identify duplicates by business event ID.
- External HTTP requests, emails, and writes to another database can run twice. Use separate deduplication or an outbox.
- Order is guaranteed only within a partition. If the order for a key matters, set that key when you publish.
- Do not edit checkpoint rows while the app is running.
