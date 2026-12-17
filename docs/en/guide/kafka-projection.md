---
description: Update a SQL read model from Kafka events and resume from each partition's checkpoint
---

# Update a SQL read model from Kafka {#kafka-sql-projection}

`SqlKafkaProjection` consumes Kafka events and updates a SQL read model. It stores the table changes and the next offset in one database transaction. If the application stops just after adding a sale, it can restart without adding the amount from that record again.

## Dependencies and tables

Add `vaxcer-data-kafka`, `vaxcer-data`, and the R2DBC driver for your database. Set `vaxcer.data.kafka.bootstrap-servers` to your broker addresses and `vaxcer.data.datasource.url` to the database URL for the read model. [Kafka messaging](./messaging) · [Databases](./data/rdb/)

Create the following checkpoint table with a database migration before starting the application.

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

Use this DDL as written on PostgreSQL. On MySQL or MariaDB, add `ENGINE=InnoDB DEFAULT CHARACTER SET ascii COLLATE ascii_bin` after the closing parenthesis. `SqlKafkaProjection` does not support H2, SQL Server, or Oracle. Kafka topic names are case-sensitive. The read model table must also support transactions.

## Aggregate sales by store

In this example, the key of each message on `sales` is the store ID. The value contains the bytes of a decimal string representing a whole-number amount. Create the following read model table on PostgreSQL.

```sql
CREATE TABLE store_sales_v1 (
    store_id VARCHAR(128) PRIMARY KEY,
    amount BIGINT NOT NULL
);
```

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

### Resume after partition assignment

Instances updating the same read model share the projection name and version. The example's default Kafka group is `vaxcer.projection.store-sales.v1`. Without a checkpoint, the projection reads from the earliest retained Kafka offset. With a checkpoint, it starts at the next offset stored in the database.

To set a group name, pass the same value to every instance, for example `group = "sales-reporting"`. The database identifies a checkpoint by projection name, version, topic, and partition. Stop the old group before changing groups. Otherwise, both groups can update the same checkpoint.

By default, offsets are stored only in the database. To record progress in the Kafka group as well, set `commitOffsetsToKafka = true` in the constructor. The projection commits the validated starting position to Kafka on partition assignment, then commits the next offset after each successful database transaction.

A failed broker commit leaves the completed database transaction intact. When the partition is assigned again, processing resumes from the database checkpoint. Use `rebalanceListener` for partition assignment and revocation callbacks. [Subscription callbacks](./messaging#partition-lifecycle)

The `DatabaseClient` passed to the handler participates in the current transaction. Finish all writes with this client in the same coroutine. An exception rolls back both the read model changes and the offset. The database rejects late writes from a consumer that has relinquished the partition.

### Detect a recreated topic

Set `verifyTopicId = true` in the `SqlKafkaProjection` constructor to check the Kafka topic ID on assignment. Give the consumer principal `DESCRIBE` access to the topic. The framework uses the consumer's broker and security settings to look up the ID once per assignment. The broker must return a topic ID. [Kafka ACLs](https://kafka.apache.org/44/security/authorization-and-acls/)

The projection records the ID on a new checkpoint. If an existing row has a different or missing ID, the projection rolls back the assignment and stops before seeking or committing offsets to Kafka. A `SubscriptionStoppedObserver` receives a `ProjectionTopicIdMismatchException` with the partition, stored ID, and broker ID. [Observe a stopped subscription](./messaging#subscription-stopped)

To read broker offsets outside the assignment callback, call `KafkaTopicInspector.inspect(topic)`. If the checkpoint has a `topic_id`, check it against the returned `topicId.toString()`. If the IDs match, compare `next_offset` with `endOffsetExclusive` for the same partition. The inspector defaults to the projection's `READ_COMMITTED` isolation level. [Read topic identity and offsets](./messaging#topic-state)

Topic ID verification is off by default. With verification off, the projection does not read or write `topic_id`, so it can use an existing checkpoint table without that column. To enable verification on an existing projection, migrate its checkpoints first.

1. Stop all instances writing that projection. If the checkpoint table predates `topic_id`, run `ALTER TABLE vaxcer_projection_checkpoint ADD COLUMN topic_id VARCHAR(22)`.
2. For existing rows, establish which Kafka topic ID produced the stored offsets. Write that ID in Kafka's 22-character, case-sensitive format to the matching projection version and partitions. The current topic name and offset range alone cannot establish its identity.
3. If you cannot establish the original ID or the topic was recreated, rebuild a new projection version or restore a matching backup. Start all instances with `verifyTopicId = true` after migration.

## Rebuild a projection

1. Create an empty read model table, such as `store_sales_v2`.
2. Configure the projection with `version = 2` to write to the new table. Incrementing the version while keeping the existing totals table would count the same sales again.
3. When the new version catches up with the old model, switch reads to the new table.

- A rebuild requires enough retained events to reconstruct the model. If retention, compaction, or topic recreation has removed the history you need, restore from a snapshot or backup. Create new checkpoints after recreating a topic.
- The transaction guarantee covers one Kafka record's effects in the same database. If a business event is published at two different Kafka offsets, deduplicate by business event ID. For external HTTP calls, emails, or writes to another database, use separate deduplication or an outbox.
- Ordering across instances is guaranteed within each partition. If order matters for a key, supply that key when publishing. Leave checkpoint rows under application control while the application is running.
