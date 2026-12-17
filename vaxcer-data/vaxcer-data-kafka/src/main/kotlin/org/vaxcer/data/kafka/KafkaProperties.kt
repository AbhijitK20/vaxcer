package org.vaxcer.data.kafka

import org.apache.kafka.clients.CommonClientConfigs
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.clients.producer.ProducerConfig
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

public class KafkaProperties(
    public val bootstrapServers: List<String>,
    public val clientProperties: Map<String, String> = emptyMap(),
    public val shutdownTimeout: Duration = 10.seconds,
    public val producerProperties: Map<String, String> = emptyMap(),
    public val consumerProperties: Map<String, String> = emptyMap(),
    public val retryBackoff: Duration = 1.seconds,
) {
    init {
        require(bootstrapServers.isNotEmpty() && bootstrapServers.none { it.isBlank() }) { "vaxcer.data.kafka.bootstrap-servers requires at least one address and each address must be nonblank" }
        require(shutdownTimeout.isPositive() && shutdownTimeout.isFinite()) { "vaxcer.data.kafka.shutdown-timeout must be finite and positive" }
        require(retryBackoff >= Duration.ZERO && retryBackoff.isFinite()) { "vaxcer.data.kafka.retry-backoff must be finite and nonnegative" }
    }

    private fun settings(overrides: Map<String, String>): MutableMap<String, Any> =
        clientProperties.toMutableMap<String, Any>().apply {
            putAll(overrides)
            putIfAbsent(CommonClientConfigs.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers)
        }

    internal fun producerSettings(): Map<String, Any> = settings(producerProperties).apply {
        require(ProducerConfig.TRANSACTIONAL_ID_CONFIG !in this) {
            "Configure a transactional publisher to use transactional.id. The default Kafka publisher does not manage transactions"
        }
        val acks = getOrDefault(ProducerConfig.ACKS_CONFIG, "all").toString().trim()
        require(acks in setOf("1", "all", "-1")) {
            "The default Kafka publisher requires broker acknowledgments. Set acks to 1, all, or -1"
        }
    }

    internal fun consumerSettings(subscription: KafkaSubscription): Map<String, Any> = settings(consumerProperties).apply {
        put(ConsumerConfig.GROUP_ID_CONFIG, subscription.group)
        put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false)
        put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 1)
        if (subscription is KafkaCheckpointSubscription) {
            put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed")
            put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "none")
        } else {
            putIfAbsent(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed")
            putIfAbsent(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
        }
    }

    internal fun adminSettings(): Map<String, Any> = settings(consumerProperties)
}
