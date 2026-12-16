package io.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.LongString
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import io.opentelemetry.context.propagation.TextMapGetter
import io.opentelemetry.context.propagation.TextMapPropagator
import io.vaxcer.messaging.Message
import io.vaxcer.messaging.MessageHeader
import java.util.Date

internal class RabbitMqMessageCodec(
    private val propagator: TextMapPropagator = W3CTraceContextPropagator.getInstance(),
) {
    fun properties(message: Message, context: Context): AMQP.BasicProperties {
        val headers = message.headers.groupBy({ it.name }, { it.value }).mapValuesTo(linkedMapOf<String, Any?>()) { (name, values) ->
            require(name != KEY && name != NULL_PAYLOAD) { "RabbitMQ header '$name' is reserved" }
            if (values.size == 1) values.single() else values
        }
        message.key?.let { headers[KEY] = it }
        if (message.payload == null) headers[NULL_PAYLOAD] = true
        propagator.inject(context, headers) { carrier, key, value -> carrier?.set(key, value) }
        return AMQP.BasicProperties.Builder().deliveryMode(2).timestamp(Date()).headers(headers).build()
    }

    fun decode(properties: AMQP.BasicProperties, body: ByteArray): Message {
        val headers = properties.headers.orEmpty()
        val values = buildList {
            for ((name, value) in headers) {
                if (name == KEY || name == NULL_PAYLOAD) continue
                val entries = if (value is List<*>) value else listOf(value)
                for (entry in entries) {
                    val bytes = bytes(entry)
                    if (bytes != null || entry == null) add(MessageHeader(name, bytes))
                }
            }
        }
        val payload = body.takeUnless { headers[NULL_PAYLOAD] == true && it.isEmpty() }
        return Message(payload, bytes(headers[KEY]), values)
    }

    fun context(properties: AMQP.BasicProperties): Context = propagator.extract(Context.root(), properties.headers, HeaderGetter)

    private object HeaderGetter : TextMapGetter<Map<String, Any?>> {
        override fun get(carrier: Map<String, Any?>?, key: String): String? =
            getAll(carrier, key).let { if (it.hasNext()) it.next() else null }

        override fun getAll(carrier: Map<String, Any?>?, key: String): Iterator<String> {
            val value = carrier?.get(key) ?: return emptyList<String>().iterator()
            val entries = if (value is List<*>) value else listOf(value)
            return entries.asSequence().mapNotNull { bytes(it)?.decodeToString() }.iterator()
        }
    }

    private companion object {
        const val KEY = "x-vaxcer-key"
        const val NULL_PAYLOAD = "x-vaxcer-null-payload"

        fun bytes(value: Any?): ByteArray? = when (value) {
            is ByteArray -> value
            is LongString -> value.bytes
            is String, is Number, is Boolean -> value.toString().encodeToByteArray()
            else -> null
        }
    }
}

internal class RabbitMqRoute(val exchange: String, val routingKey: String) {
    companion object {
        fun parse(destination: String): RabbitMqRoute {
            require(destination.isNotBlank()) { "A RabbitMQ publish destination must not be blank" }
            return RabbitMqRoute(destination.substringBefore('/', ""), destination.substringAfter('/', destination))
        }
    }
}
