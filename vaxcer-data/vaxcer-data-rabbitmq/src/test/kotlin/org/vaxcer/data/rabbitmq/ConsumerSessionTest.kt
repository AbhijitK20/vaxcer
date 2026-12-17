package org.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.CancelCallback
import com.rabbitmq.client.Channel
import com.rabbitmq.client.DeliverCallback
import com.rabbitmq.client.Delivery
import com.rabbitmq.client.Envelope
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessageSubscription
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ConsumerSessionTest {
    @Test
    fun `a broker cancellation during handling prevents acknowledgment and rejection`() = runTest {
        for (success in listOf(true, false)) {
            lateinit var cancel: CancelCallback
            val commands = mutableListOf<String>()
            val channel = Proxy.newProxyInstance(Channel::class.java.classLoader, arrayOf(Channel::class.java)) { _, method, args ->
                when (method.name) {
                    "isOpen" -> true
                    "basicConsume" -> {
                        cancel = args[3] as CancelCallback
                        val delivery = Delivery(Envelope(1, false, "", "orders"), AMQP.BasicProperties.Builder().build(), byteArrayOf())
                        (args[2] as DeliverCallback).handle("consumer", delivery)
                        "consumer"
                    }
                    "basicAck", "basicReject" -> commands.add(method.name)
                    else -> null
                }
            } as Channel
            val subscription = object : MessageSubscription {
                override val group = "fulfillment"
                override val destination = "orders"
                override suspend fun handle(message: Message) {
                    commands.add("handle")
                    cancel.handle("consumer")
                    if (!success) error("Cannot process the order")
                }
            }
            val settings = RabbitMqProperties("amqp://localhost", maxRetries = 0)
            val handler = RabbitMqDeliveryHandler(settings, subscription, RabbitMqMessageCodec(), emptyList())
            ConsumerSession(channel, "orders", 1).use { session ->
                assertFailsWith<IOException> { session.consume(handler) }
            }
            assertEquals(listOf("handle"), commands)
        }
    }
}
