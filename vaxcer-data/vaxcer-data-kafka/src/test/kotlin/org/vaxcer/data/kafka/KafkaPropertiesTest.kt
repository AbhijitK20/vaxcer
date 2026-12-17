package org.vaxcer.data.kafka

import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.common.TopicPartition
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class KafkaPropertiesTest {
    private val subscription = object : KafkaSubscription {
        override val topic = "orders"
        override val group = "fulfillment"
        override suspend fun handle(record: ConsumerRecord<ByteArray, ByteArray>) = Unit
    }

    @Test
    fun `when shared and client settings overlap then producer and consumer overrides apply independently`() {
        val properties = KafkaProperties(
            bootstrapServers = listOf("broker:9092"),
            clientProperties = mapOf("security.protocol" to "SSL", "client.id" to "shared"),
            producerProperties = mapOf("bootstrap.servers" to "outbound:9092", "client.id" to "sender", "linger.ms" to "15"),
            consumerProperties = mapOf("fetch.min.bytes" to "64"),
        )

        val producer = properties.producerSettings()
        val consumer = properties.consumerSettings(subscription)
        assertEquals("outbound:9092", producer["bootstrap.servers"])
        assertEquals(listOf("broker:9092"), consumer["bootstrap.servers"])
        assertEquals("SSL", producer["security.protocol"])
        assertEquals("SSL", consumer["security.protocol"])
        assertEquals("sender", producer["client.id"])
        assertEquals("shared", consumer["client.id"])
        assertEquals("15", producer["linger.ms"])
        assertEquals("64", consumer["fetch.min.bytes"])
        assertFalse("fetch.min.bytes" in producer)
        assertFalse("linger.ms" in consumer)
    }

    @Test
    fun `when the producer configures acknowledgments then only modes that wait for a broker are accepted`() {
        val brokers = listOf("broker:9092")
        for (acknowledgments in listOf("1", "all", "-1")) {
            val properties = KafkaProperties(brokers, producerProperties = mapOf("acks" to acknowledgments))
            assertEquals(acknowledgments, properties.producerSettings()["acks"])
        }
        val unacknowledged = KafkaProperties(brokers, producerProperties = mapOf("acks" to "0"))
        val failure = assertFailsWith<IllegalArgumentException> { unacknowledged.producerSettings() }
        assertContains(failure.message.orEmpty(), "acks")
    }

    @Test
    fun `when a subscription owns external checkpoints then consumer isolation is fixed to read committed`() {
        val properties = KafkaProperties(
            bootstrapServers = listOf("broker:9092"),
            consumerProperties = mapOf(
                "group.id" to "other",
                "enable.auto.commit" to "true",
                "max.poll.records" to "10",
                "isolation.level" to "read_uncommitted",
                "auto.offset.reset" to "latest",
            ),
        )
        val consumer = properties.consumerSettings(subscription)
        assertEquals("fulfillment", consumer["group.id"])
        assertEquals(false, consumer["enable.auto.commit"])
        assertEquals(1, consumer["max.poll.records"])
        assertEquals("read_uncommitted", consumer["isolation.level"])
        assertEquals("latest", consumer["auto.offset.reset"])

        val checkpoint = object : KafkaCheckpointSubscription {
            override val topic = subscription.topic
            override val group = subscription.group
            override suspend fun nextOffset(partition: TopicPartition): Long? = null
            override suspend fun handle(record: ConsumerRecord<ByteArray, ByteArray>) = Unit
        }
        val external = properties.consumerSettings(checkpoint)
        assertEquals("read_committed", external["isolation.level"])
        assertEquals("none", external["auto.offset.reset"])
    }

    @Test
    fun `when shared or producer settings contain a transactional ID then the default publisher rejects them`() {
        val transactional = mapOf("transactional.id" to "transaction-1")
        val brokers = listOf("broker:9092")
        val configs = listOf(
            KafkaProperties(brokers, clientProperties = transactional),
            KafkaProperties(brokers, producerProperties = transactional),
        )
        for (config in configs) {
            val failure = assertFailsWith<IllegalArgumentException> { config.producerSettings() }
            assertContains(failure.message.orEmpty(), "transactional.id")
        }
    }

    @Test
    fun `when retry backoff is configured then only finite nonnegative durations are accepted`() {
        val brokers = listOf("broker:9092")
        assertEquals(Duration.ZERO, KafkaProperties(brokers, retryBackoff = Duration.ZERO).retryBackoff)
        assertFailsWith<IllegalArgumentException> { KafkaProperties(brokers, retryBackoff = (-1).milliseconds) }
        assertFailsWith<IllegalArgumentException> { KafkaProperties(brokers, retryBackoff = Duration.INFINITE) }
    }
}
