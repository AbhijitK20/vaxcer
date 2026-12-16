---
description: Publish and consume Kafka messages, update a SQL read model, or publish events from a SQL outbox
---

# Kafka

Add `vaxcer-data-kafka` for messaging. For SQL projections and outboxes, also add `vaxcer-data` and an R2DBC driver.

- [Publish and consume messages](../../messaging). An ordinary subscription commits the next offset to Kafka after its handler succeeds.
- [Update a SQL read model](../../kafka-projection) with `SqlKafkaProjection`. The projection stores the changes and the next offset in one database transaction. On restart, it resumes from the offset stored in the database.
- [Publish a Kafka event after a SQL commit](../../kafka-outbox) with `KafkaOutbox`. Store the event in the transaction that changes the business data. A worker reads committed events and sends them to Kafka.
