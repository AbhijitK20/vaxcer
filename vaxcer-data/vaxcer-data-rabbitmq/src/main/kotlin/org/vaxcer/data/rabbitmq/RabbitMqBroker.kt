package org.vaxcer.data.rabbitmq

import com.rabbitmq.client.Channel
import com.rabbitmq.client.Connection
import com.rabbitmq.client.ConnectionFactory
import java.io.IOException
import javax.net.ssl.SSLContext

/** Isolates consumer acknowledgments and declarations from flow control on the publishing connection. */
internal class RabbitMqBroker(private val properties: RabbitMqProperties) : AutoCloseable {
    private val timeout = properties.connectionTimeout.inWholeMilliseconds.toInt()
    private val factory = ConnectionFactory().apply {
        if (properties.endpoint.scheme == "amqps") useSslProtocol(SSLContext.getDefault())
        try {
            setUri(properties.endpoint)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid ${RabbitMqProperties.PREFIX}.uri settings")
        }
        connectionTimeout = timeout
        handshakeTimeout = timeout
        channelRpcTimeout = timeout
        isAutomaticRecoveryEnabled = false
    }
    private var consumer: Connection? = null
    private var publisher: Connection? = null
    private var closed = false

    @Synchronized
    fun connect(): Connection {
        check(!closed) { "RabbitMQ broker is closed" }
        consumer?.takeIf { it.isOpen }?.let { return it }
        val connection = factory.newConnection("vaxcer-rabbitmq-consumer")
        try {
            if (properties.declare) {
                connection.requireChannel().use { channel ->
                    for (exchange in properties.exchanges) channel.exchangeDeclare(exchange.name, exchange.type, exchange.durable)
                    for (queue in properties.queues) channel.queueDeclare(queue.name, queue.durable, false, false, queue.arguments())
                    for (binding in properties.bindings) channel.queueBind(binding.queue, binding.exchange, binding.routingKey)
                }
            }
            consumer = connection
            return connection
        } catch (failure: Throwable) {
            connection.abort(timeout)
            throw failure
        }
    }

    fun channel(): Channel = connect().requireChannel()

    fun publisherChannel(): Channel = publisherConnection().requireChannel()

    @Synchronized
    private fun publisherConnection(): Connection {
        connect()
        return publisher?.takeIf { it.isOpen } ?: factory.newConnection("vaxcer-rabbitmq-publisher").also { publisher = it }
    }

    @Synchronized
    override fun close() {
        closed = true
        try {
            publisher?.abort(timeout)
        } finally {
            publisher = null
            consumer?.abort(timeout)
            consumer = null
        }
    }

    private fun Connection.requireChannel(): Channel = openChannel().orElseThrow { IOException("No RabbitMQ channel is available") }
}
