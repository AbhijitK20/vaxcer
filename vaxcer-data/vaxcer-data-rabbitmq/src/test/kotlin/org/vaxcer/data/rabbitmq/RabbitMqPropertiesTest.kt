package org.vaxcer.data.rabbitmq

import org.vaxcer.core.env.Environment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class RabbitMqPropertiesTest {
    @Test
    fun `configuration binds indexed topology and dead letter arguments`() {
        val prefix = RabbitMqProperties.PREFIX
        val properties = Environment.of(
            "$prefix.uri" to "amqp://localhost",
            "$prefix.declare" to "true",
            "$prefix.exchanges[0].name" to "orders",
            "$prefix.queues[0].name" to "work",
            "$prefix.queues[0].dead-letter-exchange" to "dead",
            "$prefix.queues[0].dead-letter-routing-key" to "failed",
            "$prefix.bindings[0].exchange" to "orders",
            "$prefix.bindings[0].queue" to "work",
        ).bind<RabbitMqProperties>(prefix)

        assertEquals("direct", properties.exchanges.single().type)
        assertEquals(mapOf("x-dead-letter-exchange" to "dead", "x-dead-letter-routing-key" to "failed"), properties.queues.single().arguments())
        assertEquals("", properties.bindings.single().routingKey)
    }

    @Test
    fun `invalid connection details omit credentials from the error`() {
        val failure = assertFailsWith<IllegalArgumentException> { RabbitMqProperties("https://name:secret@localhost") }
        assertFalse(failure.message.orEmpty().contains("secret"))
    }

    @Test
    fun `zero prefetch cannot disable the outstanding delivery limit`() {
        assertFailsWith<IllegalArgumentException> { RabbitMqProperties("amqp://localhost", prefetch = 0) }
    }
}
