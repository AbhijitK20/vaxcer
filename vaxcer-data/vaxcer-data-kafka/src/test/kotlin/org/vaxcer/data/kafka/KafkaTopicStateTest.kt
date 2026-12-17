package org.vaxcer.data.kafka

import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo
import org.apache.kafka.clients.admin.TopicDescription
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.TopicPartitionInfo
import org.apache.kafka.common.Uuid
import java.util.Optional
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KafkaTopicStateTest {
    private val id = Uuid.randomUuid()
    private val topic = "orders"

    @Test
    fun `state includes all described partitions and preserves empty retained ranges`() {
        val state = topicState(
            describe(id, 0, 1), describe(id, 1, 0), offsets(0 to 3L, 1 to 7L), offsets(0 to 9L, 1 to 7L),
        )
        assertEquals(id, state.topicId)
        assertEquals(mapOf(0 to KafkaOffsetRange(3, 9), 1 to KafkaOffsetRange(7, 7)), state.partitions)
    }

    @Test
    fun `a different topic ID or a new partition invalidates the lookup`() {
        val before = describe(id, 0)
        val offsets = offsets(0 to 0L)
        for (after in listOf(describe(Uuid.randomUuid(), 0), describe(id, 0, 1))) {
            assertFailsWith<IllegalStateException> { topicState(before, after, offsets, offsets) }
        }
    }

    @Test
    fun `a missing unknown or inverted offset fails the whole lookup`() {
        val description = describe(id, 0, 1)
        val starts = offsets(0 to 1L, 1 to 7L)
        for (ends in listOf(offsets(0 to 4L), offsets(0 to 4L, 1 to -1L), offsets(0 to 4L, 1 to 6L))) {
            assertFailsWith<IllegalStateException> { topicState(description, description, starts, ends) }
        }
    }

    private fun describe(id: Uuid, vararg partitions: Int) = TopicDescription(
        topic, false, partitions.map { TopicPartitionInfo(it, null, emptyList(), emptyList()) }, emptySet(), id,
    )

    private fun offsets(vararg values: Pair<Int, Long>) = values.associate { (number, offset) ->
        TopicPartition(topic, number) to ListOffsetsResultInfo(offset, -1L, Optional.empty())
    }
}
