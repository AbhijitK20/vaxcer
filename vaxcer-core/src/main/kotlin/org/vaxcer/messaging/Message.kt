package org.vaxcer.messaging

/** A message with a null payload represents a tombstone on a compacted Kafka topic. */
public class Message(
    public val payload: ByteArray?,
    public val key: ByteArray? = null,
    public val headers: List<MessageHeader> = emptyList(),
)

/** A message can contain multiple headers with the same name. */
public class MessageHeader(public val name: String, public val value: ByteArray?)

public fun interface MessagePublisher {
    /** Returns when the broker acknowledges the message. */
    public suspend fun publish(destination: String, message: Message)
}

/** Instances in the same group share the work. A failure or rebalance can cause redelivery. */
public interface MessageSubscription {
    public val destination: String
    public val group: String
    public suspend fun handle(message: Message)
}

/** Selects a broker for a subscription in an application that uses more than one messaging module. */
public interface BrokerMessageSubscription : MessageSubscription {
    public val broker: String
}

/** Records processing outcomes per subscription. Latency is measured in milliseconds from message creation to successful processing. */
public interface MessageObserver {
    public fun processed(group: String, destination: String, recordAgeMillis: Long?)
    public fun failed(group: String, destination: String)
}

/** Observes the offset distance from the processed position to the readable end of a partition. */
public fun interface SubscriptionLagObserver {
    /** Receives a null `offsetDistance` when the partition assignment ends. */
    public fun lag(group: String, destination: String, partition: Int, offsetDistance: Long?)
}

/** Receives the terminal cause once when a subscription stops retrying. */
public fun interface SubscriptionStoppedObserver {
    public fun stopped(group: String, destination: String, cause: Throwable)
}
