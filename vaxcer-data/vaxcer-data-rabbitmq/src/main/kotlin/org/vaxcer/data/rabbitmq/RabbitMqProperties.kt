package org.vaxcer.data.rabbitmq

import java.net.URI
import java.net.URISyntaxException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class RabbitMqProperties(
    uri: String,
    val declare: Boolean = false,
    val exchanges: List<RabbitMqExchange> = emptyList(),
    val queues: List<RabbitMqQueue> = emptyList(),
    val bindings: List<RabbitMqBinding> = emptyList(),
    val prefetch: Int = 16,
    val maxRetries: Int = 3,
    val retryBackoff: Duration = 1.seconds,
    val connectionTimeout: Duration = 5.seconds,
    val confirmTimeout: Duration = 5.seconds,
) {
    val endpoint: URI = parseEndpoint(uri)

    init {
        require(prefetch in 1..65_535) { "$PREFIX.prefetch must be between 1 and 65535" }
        require(maxRetries >= 0) { "$PREFIX.max-retries must be nonnegative" }
        require(retryBackoff >= Duration.ZERO && retryBackoff.isFinite()) { "$PREFIX.retry-backoff must be finite and nonnegative" }
        require(connectionTimeout.inWholeMilliseconds in 1..Int.MAX_VALUE.toLong()) {
            "$PREFIX.connection-timeout must be between 1 ms and ${Int.MAX_VALUE} ms"
        }
        require(confirmTimeout.isFinite() && confirmTimeout.inWholeMilliseconds >= 1) {
            "$PREFIX.confirm-timeout must be finite and at least 1 ms"
        }
        require(exchanges.map { it.name }.distinct().size == exchanges.size) { "$PREFIX.exchanges contains duplicate names" }
        require(queues.map { it.name }.distinct().size == queues.size) { "$PREFIX.queues contains duplicate names" }
    }

    internal companion object {
        const val PREFIX = "vaxcer.messaging.rabbitmq"

        private fun parseEndpoint(value: String): URI {
            val endpoint = try {
                URI(value)
            } catch (_: URISyntaxException) {
                null
            }
            require(endpoint != null && endpoint.scheme in setOf("amqp", "amqps") && endpoint.host != null &&
                (endpoint.port == -1 || endpoint.port in 1..65_535) && endpoint.fragment == null) {
                "$PREFIX.uri must be an amqp or amqps URI with a host"
            }
            return endpoint
        }
    }
}

internal class RabbitMqExchange(val name: String, val type: String = "direct", val durable: Boolean = true) {
    init {
        require(name.isNotBlank()) { "A RabbitMQ exchange requires a name" }
        require(type in setOf("direct", "topic", "fanout")) { "A RabbitMQ exchange type must be direct, topic or fanout" }
    }
}

internal class RabbitMqQueue(
    val name: String,
    val durable: Boolean = true,
    val deadLetterExchange: String? = null,
    val deadLetterRoutingKey: String? = null,
) {
    init {
        require(name.isNotBlank()) { "A RabbitMQ queue requires a name" }
        require(deadLetterRoutingKey == null || deadLetterExchange != null) { "A dead-letter routing key requires a dead-letter exchange" }
    }

    fun arguments(): Map<String, Any> = buildMap {
        deadLetterExchange?.let { put("x-dead-letter-exchange", it) }
        deadLetterRoutingKey?.let { put("x-dead-letter-routing-key", it) }
    }
}

internal class RabbitMqBinding(val exchange: String, val queue: String, val routingKey: String = "") {
    init {
        require(exchange.isNotBlank() && queue.isNotBlank()) { "A RabbitMQ binding requires a named exchange and queue" }
    }
}
