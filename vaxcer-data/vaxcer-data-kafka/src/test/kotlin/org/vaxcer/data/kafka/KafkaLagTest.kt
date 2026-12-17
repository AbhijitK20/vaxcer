package org.vaxcer.data.kafka

import org.vaxcer.messaging.SubscriptionLagObserver
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.MockConsumer
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.common.TopicPartition
import kotlin.test.Test
import kotlin.test.assertEquals

class KafkaLagTest {
    @Test
    fun `when a partition is tracked and then revoked then lag uses completed offsets and is cleared on revocation`() {
        val partition = TopicPartition("orders", 1)
        val consumer = MockConsumer<ByteArray, ByteArray>("earliest")
        consumer.assign(listOf(partition))
        consumer.updateBeginningOffsets(mapOf(partition to 0L))
        consumer.updateEndOffsets(mapOf(partition to 30L))
        consumer.commitSync(mapOf(partition to OffsetAndMetadata(10)))
        consumer.seek(partition, 22)
        val record = ConsumerRecord("orders", 1, 21, byteArrayOf(), byteArrayOf())
        val subscription = object : KafkaSubscription {
            override val topic = "orders"
            override val group = "orders-test"
            override suspend fun handle(record: ConsumerRecord<ByteArray, ByteArray>) = Unit
        }
        val observed = mutableListOf<Long?>()
        val observer = SubscriptionLagObserver { _, _, _, value -> observed.add(value) }
        var clock = 0L
        val lag = KafkaLag(consumer, subscription, listOf(observer)) { clock }
        lag.assigned(listOf(partition))
        lag.sample(record)
        lag.advanced(partition, 22L)
        lag.sample()
        clock += 10_000_000_000L
        lag.sample()
        lag.revoked(listOf(partition))
        lag.clear()

        assertEquals(listOf(20L, 8L, null), observed)
    }
}
