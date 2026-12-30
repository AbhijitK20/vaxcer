---
description: Publish and consume Kafka messages, update a SQL read model, or publish events from a SQL outbox
---

# Kafka

Choose the guide for your Kafka task. Every task needs `vaxcer-data-kafka`. For SQL read models and the outbox, also add `vaxcer-data` and an R2DBC driver.

| Task | Feature | Duplicates |
|---|---|---|
| [Publish and consume messages](../../messaging) | `MessagePublisher`, `MessageSubscription` | A retry or a rebalance can process the same record again. |
| [Update a SQL read model from Kafka events](../../kafka-projection) | `SqlKafkaProjection` | Stores the SQL changes of each record once, because the changes and the next offset are in one database transaction. An event published as two records is applied twice. If you recreate a topic, [check the checkpoints](../../kafka-projection). |
| [Publish a Kafka event after a SQL commit](../../kafka-outbox) | `KafkaOutbox` | The same event can be sent again. In the code that receives events, use the event ID to skip duplicates. |
