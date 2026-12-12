---
description: Publish and consume Kafka messages, update a SQL read model, or publish events from a SQL outbox
---

# Kafka

- [Publish and consume messages](../../messaging) with `vaxcer-data-kafka`. An ordinary subscription commits the next offset to Kafka after its handler succeeds.
- [Update a SQL read model](../../kafka-projection) with `vaxcer-data-kafka-projection`. The projection stores the changes and the next offset in one database transaction. On restart, it resumes from the offset stored in the database.
- [Publish a Kafka event after a SQL commit](../../kafka-outbox) with `vaxcer-data-kafka-outbox`. Store the event in the transaction that changes the business data. A worker reads committed events and sends them to Kafka.
