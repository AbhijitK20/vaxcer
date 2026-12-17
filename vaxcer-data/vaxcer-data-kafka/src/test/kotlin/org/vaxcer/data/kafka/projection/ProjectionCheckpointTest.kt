package org.vaxcer.data.kafka.projection

import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.Uuid
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProjectionCheckpointTest {
    @Test
    fun `when a recreated topic contains the stored offset then only the original topic ID can resume`() {
        val partition = TopicPartition("orders", 0)
        val original = Uuid.randomUuid().toString()
        val replacement = Uuid.randomUuid().toString()
        val checkpoint = ProjectionCheckpoint("owner", 10, original)
        val error = assertFailsWith<ProjectionTopicIdMismatchException> { checkpoint.restore(partition, replacement) }
        assertEquals(original, error.storedTopicId)
        assertEquals(replacement, error.brokerTopicId)
        assertEquals(10L, checkpoint.restore(partition, original))
    }

    @Test
    fun `when an existing checkpoint has no topic ID then enabling verification requires migration`() {
        val partition = TopicPartition("orders", 1)
        val checkpoint = ProjectionCheckpoint("owner", 15)
        assertEquals(15L, checkpoint.restore(partition, null))
        val error = assertFailsWith<ProjectionTopicIdMismatchException> { checkpoint.restore(partition, Uuid.randomUuid().toString()) }
        assertNull(error.storedTopicId)
    }

    @Test
    fun `when an owned record is processed then the next checkpoint follows its offset across gaps`() {
        assertEquals(43L, ProjectionCheckpoint("worker", null).after("worker", 42))
        val checkpoint = ProjectionCheckpoint("worker", 7)
        assertEquals(8L, checkpoint.after("worker", 7))
        assertEquals(11L, checkpoint.after("worker", 10))
        assertNull(checkpoint.after("worker", 6))
    }

    @Test
    fun `when a partition has a new owner then the former owner cannot advance its checkpoint`() {
        val checkpoint = ProjectionCheckpoint("new-owner", 7)
        assertFailsWith<IllegalStateException> { checkpoint.after("old-owner", 6) }
        assertFailsWith<IllegalStateException> { checkpoint.after("old-owner", 9) }
    }
}
