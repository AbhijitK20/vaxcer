package org.vaxcer.data.rabbitmq

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.LongString
import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessageHeader
import java.util.Date
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal interface RabbitMqPropagation {
    fun inject(headers: MutableMap<String, Any?>)
    fun extract(headers: Map<String, Any?>?): CoroutineContext
}

internal class RabbitMqMessageCodec(private val propagation: RabbitMqPropagation? = null) {
    fun properties(message: Message): AMQP.BasicProperties {
        val headers = message.headers.groupBy({ it.name }, { it.value }).mapValuesTo(linkedMapOf<String, Any?>()) { (name, values) ->
            require(name != KEY && name != NULL_PAYLOAD) { "RabbitMQ header '$name' is reserved" }
            if (values.size == 1) values.single() else values
        }
        message.key?.let { headers[KEY] = it }
        if (message.payload == null) headers[NULL_PAYLOAD] = true
        propagation?.inject(headers)
        return AMQP.BasicProperties.Builder().deliveryMode(2).timestamp(Date()).headers(headers).build()
    }

    fun decode(properties: AMQP.BasicProperties, body: ByteArray): Message {
        val headers = properties.headers.orEmpty()
        val values = buildList {
            for ((name, value) in headers) {
                if (name == KEY || name == NULL_PAYLOAD) continue
                val entries = if (value is List<*>) value else listOf(value)
                for (entry in entries) {
                    val bytes = headerBytes(entry)
                    if (bytes != null || entry == null) add(MessageHeader(name, bytes))
                }
            }
        }
        val payload = body.takeUnless { headers[NULL_PAYLOAD] == true && it.isEmpty() }
        return Message(payload, headerBytes(headers[KEY]), values)
    }

    fun context(properties: AMQP.BasicProperties): CoroutineContext =
        propagation?.extract(properties.headers) ?: EmptyCoroutineContext

    private companion object {
        const val KEY = "x-vaxcer-key"
        const val NULL_PAYLOAD = "x-vaxcer-null-payload"
    }
}

internal fun headerBytes(value: Any?): ByteArray? = when (value) {
    is ByteArray -> value
    is LongString -> value.bytes
    is String, is Number, is Boolean -> value.toString().encodeToByteArray()
    else -> null
}

internal class RabbitMqRoute(val exchange: String, val routingKey: String) {
    companion object {
        fun parse(destination: String): RabbitMqRoute {
            require(destination.isNotBlank()) { "A RabbitMQ publish destination must not be blank" }
            return RabbitMqRoute(destination.substringBefore('/', ""), destination.substringAfter('/', destination))
        }
    }
}
