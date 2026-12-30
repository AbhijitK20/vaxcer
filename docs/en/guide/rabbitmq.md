---
description: Publish and consume AMQP 0-9-1 messages with RabbitMQ
---

# Messaging with RabbitMQ

Add `vaxcer-data-rabbitmq` to publish and consume RabbitMQ messages. It uses the same `MessagePublisher`, `MessageSubscription`, and `Message` interfaces as the [Kafka module](./messaging).

```kotlin
implementation("org.vaxcer:vaxcer-data-rabbitmq:1.5.0")
```

## Connect and declare broker resources

Set `vaxcer.messaging.rabbitmq.uri` in `config/profile.toml` to enable the RabbitMQ module. In this example, the `orders` exchange routes messages to the `order-work` queue, and the `orders-dead` exchange routes messages that failed to the `order-failed` queue.

```toml
[vaxcer.messaging.rabbitmq]
uri = "amqp://localhost:5672"
declare = true

[[vaxcer.messaging.rabbitmq.exchanges]]
name = "orders"

[[vaxcer.messaging.rabbitmq.exchanges]]
name = "orders-dead"

[[vaxcer.messaging.rabbitmq.queues]]
name = "order-work"
dead-letter-exchange = "orders-dead"
dead-letter-routing-key = "failed"

[[vaxcer.messaging.rabbitmq.queues]]
name = "order-failed"

[[vaxcer.messaging.rabbitmq.bindings]]
exchange = "orders"
queue = "order-work"
routing-key = "created"

[[vaxcer.messaging.rabbitmq.bindings]]
exchange = "orders-dead"
queue = "order-failed"
routing-key = "failed"
```

With `declare = true`, the app declares exchanges, queues, and bindings in that order when it starts or reconnects. The declaration fails if the broker already has an exchange or queue with the same name and different attributes. If the broker manages these resources, keep `declare = false` and set up the queues and routing before you start the app. You can also set a dead-letter exchange with a [RabbitMQ policy](https://www.rabbitmq.com/docs/dlx).

The app does not start if the connection, a declaration, or a subscription fails.

Put the user name, password, and virtual host in the URI, as in `amqp://user:password@host:5672/vhost`. To keep the password out of the configuration file, set the URI in the environment variable `VAXCER_MESSAGING_RABBITMQ_URI`. Use `amqps://` for TLS. The client verifies the certificate with the JVM trust store and also checks the hostname.

## Publish and consume a message

This example publishes an order ID to the `orders` exchange, then receives and processes it from the `order-work` queue.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessagePublisher
import org.vaxcer.messaging.MessageSubscription

@Component
class OrderEvents(private val publisher: MessagePublisher) {
    suspend fun created(orderId: String) {
        publisher.publish("orders/created", Message(orderId.encodeToByteArray()))
    }
}

@Component
class OrderListener(private val orders: Orders) : MessageSubscription {
    override val destination = "order-work"
    override val group = "fulfillment"

    override suspend fun handle(message: Message) {
        orders.fulfill(requireNotNull(message.payload).decodeToString())
    }
}
```

### Publish

In `publish(destination, message)`, the part before the first `/` is the exchange name and the rest is the routing key. Without a `/`, the message goes to the queue with the same name as `destination`. To pass the exchange and the routing key separately, use `RabbitMqPublisher.publish(exchange, routingKey, message)`.

Messages are published as persistent messages. `publish` returns after the [publisher confirm](https://www.rabbitmq.com/docs/confirms) from the broker. The app publishes one message at a time and waits for its confirm, so concurrent calls wait for earlier ones to finish.

The call fails if the broker rejects the message, if no confirm arrives within `confirm-timeout`, or if no queue can receive the message. **After a timeout, a lost connection, or a cancelled call, the broker may already have accepted the message.** If you publish again, the message can be duplicated.

### Subscribe

In `MessageSubscription`, `destination` is the queue name and `group` is a metrics label. Instances that subscribe to the same queue divide the messages among themselves. If another subscriber needs its own copy of each message, bind a separate queue to the exchange. An app can register only one subscription per queue.

### Headers

Message headers are sent as AMQP headers. Values with the same header name are grouped in an AMQP array. The order of headers with different names can change. Do not use `x-vaxcer-key` and `x-vaxcer-null-payload` in your app. They carry the message key and mark a `null` body.

### Use with Kafka

If the Kafka module is also enabled in the app, implement RabbitMQ subscriptions as `BrokerMessageSubscription` and set `broker` to `"rabbitmq"`. Kafka handles subscriptions that do not name a broker. To choose the broker when you publish, inject `RabbitMqPublisher` or `KafkaPublisher`.

## Handle failures and observe the broker

Each subscription processes one message at a time and acknowledges it when the handler succeeds. If the handler fails, the consumer waits for `retry-backoff` and tries up to `max-retries` more times. With the defaults, the handler runs at most four times. The next message of that subscription waits during the retries.

If all attempts fail, the consumer rejects the message. RabbitMQ sends a rejected message to the dead-letter exchange of the queue. **Without a dead-letter exchange, RabbitMQ discards the message.**

**The same message can be processed more than once.** If the connection drops or the app stops before the message is acknowledged, RabbitMQ returns it to the queue and delivers it again. The retry count then starts over. Write handlers that give the same result when they process a message several times.

### Reconnects and stopped subscriptions

If the connection drops, the consumer reconnects at 1-second intervals. If a queue is deleted while the app is running, the consumer also keeps trying until the queue exists again.

If the broker returns an access (403) or precondition (406) error, or a JVM failure such as `OutOfMemoryError` or `InternalError` occurs in the handler, the consumer stops that subscription. To find out about it, register a [`SubscriptionStoppedObserver`](./messaging#subscription-stopped) Vaxel. Fix the cause and restart the app.

### Shutdown

When shutdown starts, the app cancels active handlers immediately and waits up to `connection-timeout` for cleanup. Messages that were not acknowledged return to the queue and are processed again.

### Health and metrics

The `rabbitmq` [health check](./health) is part of readiness. It is `DOWN` if any subscription is disconnected or stopped. In an app without subscriptions, it checks the broker connection and reconnects if the connection was lost.

With [`vaxcer-metrics`](./metrics), the app records `vaxcer_message_attempts_total` each time a handler runs. If the message has a timestamp, it also records `vaxcer_message_age_seconds` when processing succeeds. The labels are the subscription group and the queue name.

## Propagate trace context

To pass trace context in message headers, add [`vaxcer-tracing`](./tracing). If you need propagation only for RabbitMQ, add only the OpenTelemetry Kotlin extension to `build.gradle.kts`.

```kotlin
runtimeOnly("io.opentelemetry:opentelemetry-extension-kotlin:1.68.0")
```

The publisher puts the current context in the headers. The subscription handler keeps the received context across retries. The module uses the propagator configured in the app or in the global OpenTelemetry instance. The default is W3C Trace Context.

## Configuration {#configuration}

All keys are under `vaxcer.messaging.rabbitmq`.

| Key | Default | Behavior |
| --- | --- | --- |
| `uri` | None | Enables the module. An `amqp://` or `amqps://` URI with a host |
| `declare` | `false` | Declares the configured resources when a connection opens |
| `exchanges` | Empty list | Each entry requires `name`. `type` can be `direct` (default), `topic`, or `fanout`. `durable` defaults to `true` |
| `queues` | Empty list | Each entry requires `name`. `durable` defaults to `true`. An optional `dead-letter-exchange` enables dead-lettering for the queue. An optional `dead-letter-routing-key` replaces the original routing key |
| `bindings` | Empty list | Each entry requires `exchange` and `queue`. `routing-key` defaults to an empty string |
| `prefetch` | `16` | Outstanding deliveries per subscription, from `1` to `65535` |
| `max-retries` | `3` | Number of further attempts after the first failure, for each delivery. With `0`, the message is rejected after the first failure |
| `retry-backoff` | `1s` | Delay between handler attempts. Use a finite, nonnegative duration |
| `connection-timeout` | `5s` | Timeout for each TCP connect, AMQP handshake, or channel RPC. From `1ms` to `2147483647ms` |
| `confirm-timeout` | `5s` | Time to wait for the broker confirm after publishing. Use a finite duration of at least `1ms` |
