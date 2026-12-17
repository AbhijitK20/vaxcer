package org.vaxcer.data.kafka

import org.vaxcer.messaging.SubscriptionLagObserver
import org.apache.kafka.clients.consumer.Consumer
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.TimeoutException
import org.slf4j.LoggerFactory
import java.time.Duration

/** Use only from the subscription's poll loop. The consumer position can advance before the handler finishes. */
internal class KafkaLag(
    private val consumer: Consumer<ByteArray, ByteArray>,
    private val subscription: KafkaSubscription,
    private val observers: List<SubscriptionLagObserver>,
    private val clock: () -> Long = System::nanoTime,
) {
    private val next = mutableMapOf<TopicPartition, Long?>()
    private var lastSample: Long? = null

    fun assigned(partitions: Collection<TopicPartition>) {
        for (partition in partitions) next[partition] = null
        lastSample = null
    }

    fun advanced(partition: TopicPartition, offset: Long) {
        if (partition in next) next[partition] = offset
    }

    fun revoked(partitions: Collection<TopicPartition>) {
        for (partition in partitions) {
            if (partition in next) {
                next.remove(partition)
                notify(partition, null)
            }
        }
    }

    fun clear() = revoked(next.keys.toList())

    fun sample(inFlight: ConsumerRecord<ByteArray, ByteArray>? = null) {
        val now = clock()
        if (next.isEmpty() || lastSample?.let { now - it < INTERVAL_NANOS } == true) return
        lastSample = now
        try {
            // Look up the restart offset once for each partition whose subscription has not yet processed a record.
            val unknown = next.filterValues { it == null }.keys
            val committed = if (unknown.isEmpty()) emptyMap() else consumer.committed(unknown, TIMEOUT)
            val ends = consumer.endOffsets(next.keys.toSet(), TIMEOUT)
            for ((partition, end) in ends) {
                if (partition !in next) continue
                val initial = next[partition] ?: committed[partition]?.offset() ?: when {
                    inFlight?.partition() == partition.partition() -> inFlight.offset()
                    else -> try {
                        consumer.position(partition, Duration.ZERO)
                    } catch (_: TimeoutException) {
                        continue
                    }
                }
                next[partition] = initial
                notify(partition, (end - initial).coerceAtLeast(0))
            }
        } catch (e: Exception) {
            // A failure to sample lag must not affect record processing or offset commits.
            log.debug("Could not read Kafka lag for topic {} and group {}", subscription.topic, subscription.group, e)
        }
    }

    private fun notify(partition: TopicPartition, distance: Long?) {
        for (observer in observers) {
            try {
                observer.lag(subscription.group, subscription.topic, partition.partition(), distance)
            } catch (e: Exception) {
                log.warn("Could not record Kafka lag", e)
            }
        }
    }

    private companion object {
        const val INTERVAL_NANOS: Long = 10_000_000_000
        val TIMEOUT: Duration = Duration.ofMillis(250)
        val log = LoggerFactory.getLogger(KafkaLag::class.java)
    }
}
