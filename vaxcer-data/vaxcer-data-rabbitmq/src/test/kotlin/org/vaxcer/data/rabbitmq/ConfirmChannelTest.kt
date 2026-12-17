package org.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.Return
import com.rabbitmq.client.ReturnCallback
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.TimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class ConfirmChannelTest {
    private val properties = AMQP.BasicProperties.Builder().build()
    private val body = byteArrayOf(1)

    @Test
    fun `the publisher enables confirms sends mandatory and waits for confirmation`() {
        val client = ClientChannel()
        ConfirmChannel(client.channel).publish("orders", "created", properties, body, 100)
        assertEquals(listOf("select", "publish", "confirm"), client.commands)
    }

    @Test
    fun `a return fails the publish even after a positive confirm`() {
        val client = ClientChannel(returned = true)
        val failure = assertFailsWith<IOException> {
            ConfirmChannel(client.channel).publish("orders", "created", properties, body, 100)
        }
        assertEquals("RabbitMQ returned the published message: NO_ROUTE", failure.message)
    }

    @Test
    fun `a negative or missing confirm fails the publish`() {
        val negative = assertFailsWith<IOException> {
            ConfirmChannel(ClientChannel { false }.channel).publish("orders", "created", properties, body, 100)
        }
        assertEquals("RabbitMQ negatively acknowledged the published message", negative.message)
        val missing = assertFailsWith<IOException> {
            ConfirmChannel(ClientChannel { throw TimeoutException() }.channel).publish("orders", "created", properties, body, 100)
        }
        assertIs<TimeoutException>(missing.cause)
    }

    private class ClientChannel(returned: Boolean = false, confirmed: () -> Boolean = { true }) {
        val commands = mutableListOf<String>()
        private lateinit var callback: ReturnCallback
        val channel = Proxy.newProxyInstance(Channel::class.java.classLoader, arrayOf(Channel::class.java)) { _, method, arguments ->
            when (method.name) {
                "confirmSelect" -> {
                    commands += "select"
                    null
                }
                "addReturnListener" -> {
                    callback = arguments.single() as ReturnCallback
                    null
                }
                "basicPublish" -> {
                    assertEquals(true, arguments[2])
                    commands += "publish"
                    if (returned) {
                        callback.handle(Return(312, "NO_ROUTE", "orders", "created", arguments[3] as AMQP.BasicProperties, arguments[4] as ByteArray))
                    }
                    null
                }
                "waitForConfirms" -> {
                    assertEquals(100L, arguments.single())
                    commands += "confirm"
                    confirmed()
                }
                else -> error("Unexpected channel call: ${method.name}")
            }
        } as Channel
    }
}
