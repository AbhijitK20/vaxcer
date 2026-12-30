---
description: Publish and consume Kafka messages, update a SQL read model, or publish events from a SQL outbox
---

# Kafka

Choose the guide for your Kafka task. Every task needs `vaxcer-data-kafka`. For SQL read models and the outbox, also add `vaxcer-data` and an R2DBC driver.

| Task | Feature | Duplicates |
|---|---|---|
| [Publish and consume messages](../../messaging) | `MessagePublisher`, `MessageSubscription` | A retry or a rebalance can process the same record again. |
| [Update a SQL read model from Kafka events](../../kafka-projection) | `SqlKafkaProjection` | Applies each record once, because the changes and the next offset are stored in one database transaction. |
| [Publish a Kafka event after a SQL commit](../../kafka-outbox) | `KafkaOutbox` | The same event can be sent again. Consumers identify duplicates by event ID. |
