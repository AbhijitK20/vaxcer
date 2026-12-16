package io.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.ReturnCallback
import io.opentelemetry.context.Context
import io.vaxcer.messaging.Message
import io.vaxcer.messaging.MessagePublisher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/** Publishes persistent messages and waits for a broker confirm. */
public class RabbitMqPublisher internal constructor(
    private val broker: RabbitMqBroker,
    private val properties: RabbitMqProperties,
    private val codec: RabbitMqMessageCodec,
) : MessagePublisher {
    private val mutex = Mutex()
    private var publisher: ConfirmChannel? = null

    /** Uses the default exchange for a bare queue name. The first slash separates an exchange from a routing key. */
    override suspend fun publish(destination: String, message: Message) {
        val route = RabbitMqRoute.parse(destination)
        publish(route.exchange, route.routingKey, message)
    }

    /** Publishes to an explicit [exchange] and [routingKey]. Use an empty exchange name for the default exchange. */
    public suspend fun publish(exchange: String, routingKey: String, message: Message) {
        val headers = codec.properties(message, Context.current())
        val body = message.payload ?: ByteArray(0)
        mutex.withLock {
            runInterruptible(Dispatchers.IO) {
                val channel = publisher?.takeIf { it.isOpen } ?: ConfirmChannel(broker.publisherChannel()).also { publisher = it }
                try {
                    channel.publish(exchange, routingKey, headers, body, properties.confirmTimeout.inWholeMilliseconds)
                } catch (failure: Throwable) {
                    // A late confirm after a timeout must never complete another publish.
                    publisher = null
                    channel.abort()
                    throw failure
                }
            }
        }
    }
}

internal class ConfirmChannel(private val channel: Channel) {
    private val returned = AtomicReference<String?>()

    init {
        try {
            channel.confirmSelect()
            channel.addReturnListener(ReturnCallback { returned.set(it.replyText) })
        } catch (failure: Throwable) {
            abort()
            throw failure
        }
    }

    val isOpen: Boolean get() = channel.isOpen

    fun publish(exchange: String, routingKey: String, properties: AMQP.BasicProperties, body: ByteArray, timeout: Long) {
        returned.set(null)
        channel.basicPublish(exchange, routingKey, true, properties, body)
        val confirmed = try {
            channel.waitForConfirms(timeout)
        } catch (failure: TimeoutException) {
            throw IOException("Timed out waiting for a RabbitMQ publisher confirm", failure)
        }
        if (!confirmed) throw IOException("RabbitMQ negatively acknowledged the published message")
        // For a mandatory publish the broker returns an unroutable message before it confirms it.
        returned.get()?.let { throw IOException("RabbitMQ returned the published message: $it") }
    }

    fun abort() {
        try {
            channel.abort()
        } catch (failure: Exception) {
            log.debug("Could not close the RabbitMQ publisher channel", failure)
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(ConfirmChannel::class.java)
    }
}
