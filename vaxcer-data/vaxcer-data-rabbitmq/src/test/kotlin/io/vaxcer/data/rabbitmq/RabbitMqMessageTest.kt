package io.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.impl.LongStringHelper
import io.opentelemetry.api.baggage.Baggage
import io.opentelemetry.api.baggage.propagation.W3CBaggagePropagator
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.SpanContext
import io.opentelemetry.api.trace.TraceFlags
import io.opentelemetry.api.trace.TraceState
import io.opentelemetry.context.Context
import io.vaxcer.messaging.Message
import io.vaxcer.messaging.MessageHeader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RabbitMqMessageTest {
    private val codec = RabbitMqMessageCodec()

    @Test
    fun `a bare destination routes through the default exchange`() {
        val route = RabbitMqRoute.parse("orders")
        assertEquals("", route.exchange)
        assertEquals("orders", route.routingKey)
    }

    @Test
    fun `an exchange destination keeps the rest of the routing key`() {
        val route = RabbitMqRoute.parse("events/order/created")
        assertEquals("events", route.exchange)
        assertEquals("order/created", route.routingKey)
        assertEquals("", RabbitMqRoute.parse("fanout/").routingKey)
        assertFailsWith<IllegalArgumentException> { RabbitMqRoute.parse(" ") }
    }

    @Test
    fun `binary key null payload and repeated headers round trip`() {
        val key = byteArrayOf(0, -1, 2)
        val message = Message(null, key, listOf(MessageHeader("tag", key), MessageHeader("tag", null)))
        val properties = codec.properties(message, Context.root())
        assertEquals(2, properties.deliveryMode)
        val decoded = codec.decode(properties, byteArrayOf())
        assertNull(decoded.payload)
        assertContentEquals(key, decoded.key)
        assertEquals(listOf("tag", "tag"), decoded.headers.map { it.name })
        assertContentEquals(key, decoded.headers[0].value)
        assertNull(decoded.headers[1].value)
        val emptyBody = codec.properties(Message(byteArrayOf()), Context.root())
        assertContentEquals(byteArrayOf(), codec.decode(emptyBody, byteArrayOf()).payload)
    }

    @Test
    fun `baggage extraction reads every value of an AMQP header array in order`() {
        val baggageCodec = RabbitMqMessageCodec(W3CBaggagePropagator.getInstance())
        val message = Message(byteArrayOf(), headers = listOf(
            MessageHeader("baggage", "region=apac".encodeToByteArray()),
            MessageHeader("baggage", "locale=ko".encodeToByteArray()),
        ))
        val properties = baggageCodec.properties(message, Context.root())
        val baggage = Baggage.fromContext(baggageCodec.context(properties))
        assertEquals("apac", baggage.getEntryValue("region"))
        assertEquals("ko", baggage.getEntryValue("locale"))
    }

    @Test
    fun `native string headers and trace context are readable`() {
        val incoming = AMQP.BasicProperties.Builder().headers(mapOf("content" to LongStringHelper.asLongString("order"))).build()
        assertContentEquals("order".encodeToByteArray(), codec.decode(incoming, byteArrayOf()).headers.single().value)

        val span = SpanContext.create("1234567890abcdef1234567890abcdef", "1234567890abcdef", TraceFlags.getSampled(), TraceState.getDefault())
        val outgoing = codec.properties(Message(byteArrayOf()), Context.root().with(Span.wrap(span)))
        val extracted = Span.fromContext(codec.context(outgoing)).spanContext
        assertEquals(span.traceId, extracted.traceId)
        assertEquals(span.spanId, extracted.spanId)
        assertTrue(extracted.isRemote)
    }
}
