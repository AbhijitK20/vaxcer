package org.vaxcer.data.kafka.projection

import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.Dialect
import org.vaxcer.data.Query
import org.vaxcer.data.kafka.InvalidKafkaCheckpointException
import org.vaxcer.data.kafka.KafkaCheckpointSubscription
import org.vaxcer.data.kafka.KafkaPartitionOwnershipException
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.Uuid
import java.util.UUID

/**
 * Updates a SQL read model from Kafka records. Register this projection as a Vaxel to subscribe.
 * Run [project] in the current coroutine with the supplied database so the read model and next offset commit together.
 * When replaying records with a new [version], write to a new table or to separately versioned rows.
 * Set [verifyTopicId] to check the stored `topic_id` column against Kafka on each assignment.
 */
public class SqlKafkaProjection(
    public val name: String,
    override val topic: String,
    private val database: DatabaseClient,
    public val version: Int = 1,
    override val group: String = "vaxcer.projection.$name.v$version",
    override val commitOffsetsToKafka: Boolean = false,
    override val rebalanceListener: ConsumerRebalanceListener? = null,
    private val verifyTopicId: Boolean,
    private val project: suspend (DatabaseClient, ConsumerRecord<ByteArray, ByteArray>) -> Unit,
) : KafkaCheckpointSubscription {
    public constructor(
        name: String,
        topic: String,
        database: DatabaseClient,
        version: Int = 1,
        group: String = "vaxcer.projection.$name.v$version",
        commitOffsetsToKafka: Boolean = false,
        rebalanceListener: ConsumerRebalanceListener? = null,
        project: suspend (DatabaseClient, ConsumerRecord<ByteArray, ByteArray>) -> Unit,
    ) : this(name, topic, database, version, group, commitOffsetsToKafka, rebalanceListener, false, project)

    // Keep the original JVM constructor and Kotlin default-argument signature.
    public constructor(
        name: String,
        topic: String,
        database: DatabaseClient,
        version: Int = 1,
        project: suspend (DatabaseClient, ConsumerRecord<ByteArray, ByteArray>) -> Unit,
    ) : this(name, topic, database, version, commitOffsetsToKafka = false, project = project)

    init {
        require(name.matches(Regex("[a-zA-Z0-9._-]{1,128}"))) { "Projection names must contain 1 to 128 ASCII letters, digits, periods, underscores, or hyphens" }
        require(version > 0) { "Projection version must be positive" }
        require(group.isNotBlank()) { "A projection requires a nonblank consumer group" }
    }

    private val owner = UUID.randomUUID().toString()
    private val topicIdColumn = if (verifyTopicId) ", topic_id" else ""
    private val claim = """
        INSERT INTO vaxcer_projection_checkpoint
            (projection_name, projection_version, topic, partition_id, owner_id, next_offset$topicIdColumn)
        VALUES (:name, :version, :topic, :partition, :owner, NULL${if (verifyTopicId) ", :topicId" else ""})
    """.trimIndent() + when (database.dialect) {
        Dialect.POSTGRESQL -> " ON CONFLICT (projection_name, projection_version, topic, partition_id) DO UPDATE SET owner_id = EXCLUDED.owner_id"
        Dialect.MYSQL, Dialect.MARIADB -> " ON DUPLICATE KEY UPDATE owner_id = :owner"
        else -> throw IllegalArgumentException("SqlKafkaProjection requires PostgreSQL, MySQL, or MariaDB")
    }

    /** Claims the assigned partition for this consumer and reads its next offset from the database. */
    override suspend fun nextOffset(partition: TopicPartition): Long? {
        if (verifyTopicId) throw InvalidKafkaCheckpointException("Topic ID required to restore projection '$name' ($partition)")
        return database.transactional { claimPartition(partition, null) }
    }

    override suspend fun nextOffsets(partitions: Collection<TopicPartition>, topicId: suspend () -> Uuid): Map<TopicPartition, Long?> {
        if (!verifyTopicId || partitions.isEmpty()) return super.nextOffsets(partitions, topicId)
        val id = topicId()
        if (id == Uuid.ZERO_UUID) throw InvalidKafkaCheckpointException("The broker did not provide a topic ID for '$topic'")
        // Keep all old owners and offsets if any partition belongs to a different topic.
        return database.transactional {
            val brokerId = id.toString()
            partitions.sortedBy { it.partition() }.associateWith { claimPartition(it, brokerId) }
        }
    }

    private suspend fun claimPartition(partition: TopicPartition, topicId: String?): Long? {
        require(partition.topic() == topic) { "The assigned partition belongs to a different topic than the projection" }
        val query = checkpointQuery(claim, partition.partition()).bind("owner", owner)
        if (topicId != null) query.bind("topicId", topicId)
        query.execute()
        return lockedCheckpoint(partition.partition()).restore(partition, topicId)
    }

    override suspend fun handle(record: ConsumerRecord<ByteArray, ByteArray>) {
        require(record.topic() == topic) { "The record belongs to a different topic than the projection" }
        val partition = record.partition()
        database.transactional {
            val next = lockedCheckpoint(partition).after(owner, record.offset()) ?: return@transactional
            project(database, record)
            val updated = checkpointQuery(
                "UPDATE vaxcer_projection_checkpoint SET next_offset = :next WHERE $KEY",
                partition,
            ).bind("next", next).execute()
            check(updated == 1L) { "Could not save the checkpoint for projection '$name' ($topic-$partition)" }
        }
    }

    private suspend fun lockedCheckpoint(partition: Int): ProjectionCheckpoint =
        checkpointQuery("SELECT owner_id, next_offset$topicIdColumn FROM vaxcer_projection_checkpoint WHERE $KEY FOR UPDATE", partition)
            .map { row ->
                val topicId: String? = if (verifyTopicId) row.getOrNull("topic_id") else null
                ProjectionCheckpoint(row.get("owner_id"), row.getOrNull("next_offset"), topicId)
            }.one()

    private fun checkpointQuery(sql: String, partition: Int): Query = database.sql(sql)
        .bind("name", name).bind("version", version).bind("topic", topic).bind("partition", partition)

    private companion object {
        const val KEY = "projection_name = :name AND projection_version = :version AND topic = :topic AND partition_id = :partition"
    }
}

internal class ProjectionCheckpoint(private val owner: String, private val nextOffset: Long?, private val topicId: String? = null) {
    fun restore(partition: TopicPartition, brokerTopicId: String?): Long? {
        if (brokerTopicId != null && topicId != brokerTopicId) {
            throw ProjectionTopicIdMismatchException(partition, topicId, brokerTopicId)
        }
        return nextOffset
    }

    fun after(currentOwner: String, recordOffset: Long): Long? {
        if (currentOwner != owner) throw KafkaPartitionOwnershipException("Another consumer owns this projection partition")
        require(recordOffset >= 0) { "Kafka offsets must be nonnegative" }
        if (nextOffset != null && recordOffset < nextOffset) return null
        // Offsets can have gaps in compacted or transactional topics.
        return Math.incrementExact(recordOffset)
    }
}

/** The stored topic ID differs from Kafka's ID. A null [storedTopicId] identifies an unmigrated checkpoint. */
public class ProjectionTopicIdMismatchException(
    public val partition: TopicPartition,
    public val storedTopicId: String?,
    public val brokerTopicId: String,
) : InvalidKafkaCheckpointException("Kafka topic ID mismatch for $partition: checkpoint=${storedTopicId ?: "missing"}, broker=$brokerTopicId")
