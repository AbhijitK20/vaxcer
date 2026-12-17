package org.vaxcer.data.kafka

import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessageHeader
import org.vaxcer.messaging.MessageSubscription
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.Uuid

/** A subscription that needs the partition, offset, or timestamp of each Kafka record. */
public interface KafkaSubscription {
    public val topic: String
    public val group: String
    /** Runs on the poll thread. Assignment runs before checkpoint recovery. Keep callbacks short. */
    public val rebalanceListener: ConsumerRebalanceListener? get() = null
    public suspend fun handle(record: ConsumerRecord<ByteArray, ByteArray>)
}

/** In [handle], write the result and the next offset together in the same store. */
public interface KafkaCheckpointSubscription : KafkaSubscription {
    /** Also commits the validated starting position and each successfully processed next offset to Kafka. */
    public val commitOffsetsToKafka: Boolean get() = false

    /**
     * Returns the next offset for a newly assigned partition. A null offset starts at the earliest retained record.
     * Throw [InvalidKafkaCheckpointException] if the stored checkpoint requires repair. The consumer stops this
     * subscription. After repairing the checkpoint, restart the application to resume consumption.
     */
    public suspend fun nextOffset(partition: TopicPartition): Long?

    /**
     * Restores one assignment before any seeks or Kafka commits. Return an entry for each partition.
     * Call [topicId] to obtain the current broker topic ID when the checkpoint store verifies topic identity.
     */
    public suspend fun nextOffsets(partitions: Collection<TopicPartition>, topicId: suspend () -> Uuid): Map<TopicPartition, Long?> =
        partitions.associateWith { nextOffset(it) }
}

/** Signals that [KafkaCheckpointSubscription.nextOffset] cannot safely resume from a stored checkpoint. */
public open class InvalidKafkaCheckpointException(message: String) : IllegalStateException(message)

/** The external store rejected a write from the previous owner. The consumer rejoins the group and reloads the checkpoint. */
public class KafkaPartitionOwnershipException(message: String) : IllegalStateException(message)

internal class MessageListener(private val subscription: MessageSubscription) : KafkaSubscription {
    override val topic get() = subscription.destination
    override val group get() = subscription.group

    override suspend fun handle(record: ConsumerRecord<ByteArray, ByteArray>) {
        val headers = record.headers().map { MessageHeader(it.key(), it.value()) }
        subscription.handle(Message(record.value(), record.key(), headers))
    }
}
