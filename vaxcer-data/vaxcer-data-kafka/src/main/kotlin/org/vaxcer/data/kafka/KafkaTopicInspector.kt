package org.vaxcer.data.kafka

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import org.apache.kafka.clients.admin.Admin
import org.apache.kafka.clients.admin.ListOffsetsOptions
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo
import org.apache.kafka.clients.admin.OffsetSpec
import org.apache.kafka.clients.admin.TopicDescription
import org.apache.kafka.common.IsolationLevel
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.Uuid
import kotlin.time.toJavaDuration

/** The retained offset interval for one partition. Both offsets are equal for an empty interval. */
public data class KafkaOffsetRange(public val startOffset: Long, public val endOffsetExclusive: Long)

/** Broker topic identity and offset ranges keyed by partition number. */
public data class KafkaTopicState(public val topicId: Uuid, public val partitions: Map<Int, KafkaOffsetRange>)

/** Reads broker metadata for any topic accessible with the module's consumer credentials. */
public class KafkaTopicInspector(private val properties: KafkaProperties) : AutoCloseable {
    private var admin: Admin? = null
    private var closed = false

    /**
     * Reads all partitions independently of any consumer group. With [IsolationLevel.READ_COMMITTED],
     * the exclusive end is the last stable offset. Reads on different partitions and requests are not atomic.
     * Fails if a broker request fails, an offset is unavailable, or the observed topic ID or partition set changes.
     */
    public suspend fun inspect(topic: String, isolation: IsolationLevel = IsolationLevel.READ_COMMITTED): KafkaTopicState =
        withContext(Dispatchers.IO) {
            require(topic.isNotBlank()) { "A Kafka topic name is required" }
            val client = client()
            val before = client.describe(topic)
            check(before.topicId() != Uuid.ZERO_UUID) { "The broker did not provide a topic ID for '$topic'" }
            val partitions = before.partitions().map { TopicPartition(topic, it.partition()) }
            val options = ListOffsetsOptions(isolation)
            suspend fun offsets(spec: OffsetSpec) =
                client.listOffsets(partitions.associateWith { spec }, options).all().toCompletionStage().await()
            val starts = offsets(OffsetSpec.earliest())
            val ends = offsets(OffsetSpec.latest())
            topicState(before, client.describe(topic), starts, ends)
        }

    internal suspend fun topicId(topic: String): Uuid = client().describe(topic).topicId()

    private suspend fun Admin.describe(topic: String): TopicDescription =
        describeTopics(listOf(topic)).topicNameValues().getValue(topic).toCompletionStage().await()

    @Synchronized
    private fun client(): Admin {
        check(!closed) { "The Kafka topic inspector is closed" }
        return admin ?: Admin.create(properties.adminSettings()).also { admin = it }
    }

    override fun close() {
        val client = synchronized(this) {
            closed = true
            admin.also { admin = null }
        }
        client?.close(properties.shutdownTimeout.toJavaDuration())
    }
}

internal fun topicState(
    before: TopicDescription,
    after: TopicDescription,
    starts: Map<TopicPartition, ListOffsetsResultInfo>,
    ends: Map<TopicPartition, ListOffsetsResultInfo>,
): KafkaTopicState {
    val topic = before.name()
    val partitions = before.partitions().map { it.partition() }.toSet()
    check(before.topicId() == after.topicId() && partitions == after.partitions().map { it.partition() }.toSet()) {
        "Kafka topic '$topic' changed while reading offsets. Retry the lookup"
    }
    val ranges = partitions.associateWith { number ->
        val partition = TopicPartition(topic, number)
        val start = starts[partition]?.offset()
        val end = ends[partition]?.offset()
        check(start != null && end != null && start >= 0 && end >= start) {
            "Kafka returned an unavailable or inconsistent offset range for $partition: start=$start, end=$end"
        }
        KafkaOffsetRange(start, end)
    }
    return KafkaTopicState(before.topicId(), ranges)
}
