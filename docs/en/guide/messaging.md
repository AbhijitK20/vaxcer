---
description: Publish and consume Kafka messages, and handle retries, offset commits, and stopped subscriptions
---

# Publish and consume Kafka messages

Add `vaxcer-data-kafka` to publish and consume Kafka messages. For RabbitMQ, see the [RabbitMQ guide](./rabbitmq).

```kotlin
implementation("org.vaxcer:vaxcer-data-kafka:1.5.0")
```

The message format and the publishing and subscription interfaces are in the `org.vaxcer.messaging` package of `vaxcer-core`. A library that uses only these interfaces needs only `vaxcer-core`.

## Connect to a broker

Set `bootstrap-servers` in `config/profile.toml` to enable the Kafka module.

```toml
[vaxcer.data.kafka]
bootstrap-servers = ["localhost:9092"]
```

`bootstrap-servers` accepts a list of addresses or a comma-separated string.

## Publish a message

Inject `MessagePublisher` and call `publish`. `publish` returns after the broker acknowledges the record.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessagePublisher

@Component
class OrderEvents(private val publisher: MessagePublisher) {
    suspend fun created(orderId: String, json: String) {
        publisher.publish("orders", Message(payload = json.encodeToByteArray(), key = orderId.encodeToByteArray()))
    }
}
```

The message body and the key are byte arrays. Headers keep their order and can have duplicate names. To publish a deletion marker (tombstone) for a key, supply that key and a `null` body.

The default partitioner sends messages with the same key to the same partition. If the partition count changes, a key can move to another partition. To choose a partition or get the offset that the broker assigned, use `KafkaPublisher.send(ProducerRecord)`.

**The broker may have stored the record even if the call fails or is cancelled.** If you publish again, the message can be duplicated.

To publish an event only after a SQL transaction commits, write it to the [Kafka outbox](./kafka-outbox) in that transaction. Pending events can still be published after the app restarts.

## Subscribe

Register a `MessageSubscription` as a Vaxel. `destination` is the topic name, and `group` is the Kafka consumer group name.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessageSubscription

@Component
class OrderListener(private val orders: Orders) : MessageSubscription {
    override val destination = "orders"
    override val group = "order-fulfillment"

    override suspend fun handle(message: Message) {
        val payload = message.payload ?: return
        orders.apply(payload.decodeToString())
    }
}
```

Instances that subscribe with the same topic and group divide the partitions among themselves. If another subscription must read the whole topic separately, use a different group name. An app can register only one subscription for the same topic and group.

Each subscription processes one record at a time. It commits the next offset after the handler returns normally. If the group has no committed offset, it reads from the first record that remains in the partition. To change the start position, see [Subscription read positions](#subscription-read-positions).

In the default web mode, consumers start after the HTTP server opens its port. In [worker mode](./application-modes), they start right after container initialization. `runVaxcerContext`, which runs a one-time task, does not start consumers.

### Failures and retries

**The same record can be processed more than once.** If the app stops or the partition is reassigned after the handler finishes but before the offset is committed, the record is read again. For work that must not run twice, such as a payment, use a key that identifies duplicates.

If the handler fails, the consumer pauses that partition for `vaxcer.data.kafka.retry-backoff` (1 second by default) and reads the same record again. The number of retries is not limited. The partition does not move to the next record until the handler succeeds. Other partitions continue. To skip a record that you cannot process, store it elsewhere in the handler and return normally.

The consumer reconnects after a network failure, a topic metadata timeout, or a rebalance during a commit.

In the following cases, the consumer logs the error and stops that subscription. Other subscriptions and the app keep running. Fix the cause and restart the app.

- Kafka rejects the topic name (`InvalidTopicException`).
- Authentication or authorization fails.
- An offset cannot be recovered, or the broker version is not supported.
- Another consumer with the same `group.instance.id` joins the group.
- A JVM failure such as `OutOfMemoryError` or `InternalError` occurs in the handler. The current record is not committed.

### Observe a stopped subscription {#subscription-stopped}

The Kafka module does not register a [health check](./health), so readiness does not change when a subscription stops. To find out about it, register an `org.vaxcer.messaging.SubscriptionStoppedObserver` Vaxel. When a subscription stops, vaxcer calls `stopped(group, destination, cause)` once. It does not call the function at normal shutdown or on a reconnect.

### Cancellation and shutdown

When a rebalance revokes a partition that is being processed, the consumer cancels the handler and does not commit the offset. The new owner processes the record again.

At shutdown, the consumer processes no new records and waits for the active handler for `vaxcer.data.kafka.shutdown-timeout` (10 seconds by default). After that, it cancels the handler and waits until cleanup finishes. If the handler does not respond to coroutine cancellation, the app does not finish shutting down.

### Record metadata and subscription lag

If you need the topic, partition, offset, or timestamp, implement `KafkaSubscription` instead of `MessageSubscription`. Its handler receives a Kafka `ConsumerRecord`. To store a read model and the read position in one SQL transaction, see [Update a SQL read model from Kafka](./kafka-projection).

Register a `MessageObserver` Vaxel to measure processing results. Register a `SubscriptionLagObserver` to receive the lag of each partition about every 10 seconds. Lag is the readable end offset minus the next offset to process. Offsets can have gaps, so the lag can differ from the number of remaining records. The observer receives `null` when the partition is revoked. [`vaxcer-metrics`](./metrics) provides this value as a Prometheus metric.

## Kafka client settings

Set Kafka client properties with their original key names. Put shared TLS and SASL settings in `client-properties`. Put settings for only the producer or only the consumers in `producer-properties` or `consumer-properties`. For the same key, the role-specific value takes precedence.

```toml
[vaxcer.data.kafka]
bootstrap-servers = ["localhost:9092"]
retry-backoff = "250ms"

[vaxcer.data.kafka.client-properties]
"security.protocol" = "SSL"

[vaxcer.data.kafka.producer-properties]
"compression.type" = "lz4"
"linger.ms" = 10

[vaxcer.data.kafka.consumer-properties]
"auto.offset.reset" = "latest"
```

### Producer acknowledgments and idempotence

By default, the publisher uses `acks=all` and idempotent publishing. To wait only for the leader, set `acks = 1` in `producer-properties`. An acknowledged message can then be lost if the leader stops before it replicates the record. Kafka also disables idempotence by default in this case. To set `"enable.idempotence" = true` explicitly, satisfy Kafka's idempotence requirements, including `acks=all`. [Kafka producer configuration](https://kafka.apache.org/44/configuration/producer-configs/)

The default publisher waits for an acknowledgment, so it rejects `acks=0` and `transactional.id`. To manage transactions yourself, register your own publisher as a `MessagePublisher` Vaxel.

### Subscription read positions

`auto.offset.reset` is the start position when the group has no valid committed position. The default in vaxcer is `earliest`. If you change it to `latest`, the subscription starts at the end of the partition and does not process records that were published before.

By default, ordinary subscriptions read only records from committed transactions. Set `"isolation.level" = "read_uncommitted"` to also allow records from aborted transactions.

The subscription manages `group.id`, `max.poll.records`, and `enable.auto.commit`, so you cannot change them. Subscriptions that update a SQL read model always use `read_committed` and resume from the database checkpoint.

## Read topic identity and offsets {#topic-state}

Inject `KafkaTopicInspector` to read the broker's topic ID and the offset range of every partition. You can call it without a subscription or while another instance owns some partitions. It uses the broker addresses and security settings of the consumer, so grant that account `DESCRIBE` access to the topic.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.data.kafka.KafkaTopicInspector
import org.vaxcer.data.kafka.KafkaTopicState

@Component
class OrderTopic(private val topics: KafkaTopicInspector) {
    suspend fun state(): KafkaTopicState = topics.inspect("orders")
}
```

| Value | Meaning |
|---|---|
| `topicId` | The topic ID. It changes when a topic is recreated under the same name. |
| `partitions` | The offset range for each partition number |
| `startOffset` | The first offset that remains |
| `endOffsetExclusive` | The end boundary. The range does not include this offset. |

In an empty partition, both offsets are equal and can be greater than zero. Offsets can have gaps, so you cannot calculate the exact number of records from the difference. The ranges of different partitions are also read at slightly different times.

The default isolation level of `inspect` is `IsolationLevel.READ_COMMITTED`, whatever the subscription settings are. The end boundary is then the last stable offset. An open transaction can hold it below the high watermark. To read the high watermark, pass `org.apache.kafka.common.IsolationLevel.READ_UNCOMMITTED`. [Kafka offset semantics](https://kafka.apache.org/44/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html)

If the topic ID or the partitions change during the read, the call throws `IllegalStateException`. Read again and compare the topic ID with the one you saved. If the topic is missing or access is denied, the caller receives the Kafka client error.

## Partition assignment and external checkpoints {#partition-lifecycle}

To run code when a partition is assigned, revoked, or lost, set `KafkaSubscription.rebalanceListener` to a Kafka `ConsumerRebalanceListener`. The assignment callback runs before the consumer reads checkpoints. On revocation or loss, the consumer requests cancellation of the active handler before it calls the callback. Callbacks run on the poll thread, so keep them short.

To store the read position yourself instead of in Kafka, implement `KafkaCheckpointSubscription`.

- `nextOffset(partition)` returns the next offset to read. Return `null` if no position is stored. The consumer then starts at the first offset that remains.
- `handle` must save the data changes and the next offset together in the same store before it returns.
- To check whether the topic was recreated, override `nextOffsets(partitions, topicId)` and compare the topic ID with the one you stored.

If a stored offset is outside the range that remains in Kafka, the consumer stops the subscription and does not skip data. If you find that a checkpoint cannot be resumed, for example because it belongs to a previous topic, throw `InvalidKafkaCheckpointException`. The consumer stops the subscription before it commits a start position. Repair the checkpoint and restart the app. For a temporary store failure, pass on the original exception. The consumer then reconnects.

To use Kafka group lag monitoring as well, set `commitOffsetsToKafka = true` on the subscription. The consumer validates all assigned start positions and commits them to Kafka. After that, it commits the next offset each time the handler succeeds. Restarts still read the position from the external store.
