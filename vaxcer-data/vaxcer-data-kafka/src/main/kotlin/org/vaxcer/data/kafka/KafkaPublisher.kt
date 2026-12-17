package org.vaxcer.data.kafka

import org.vaxcer.messaging.Message
import org.vaxcer.messaging.MessagePublisher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.clients.producer.RecordMetadata
import org.apache.kafka.common.header.internals.RecordHeader
import org.apache.kafka.common.serialization.ByteArraySerializer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.toJavaDuration

public class KafkaPublisher(properties: KafkaProperties) : MessagePublisher, AutoCloseable {
    private val closeTimeout = properties.shutdownTimeout.toJavaDuration()
    private val producer = KafkaProducer(properties.producerSettings(), ByteArraySerializer(), ByteArraySerializer())

    override suspend fun publish(destination: String, message: Message) {
        val headers = message.headers.map { RecordHeader(it.name, it.value) }
        send(ProducerRecord(destination, null, message.key, message.payload, headers))
    }

    /** Sends a record to a chosen partition or returns Kafka metadata. The send call can wait for metadata or buffer space. */
    public suspend fun send(record: ProducerRecord<ByteArray, ByteArray>): RecordMetadata = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            producer.send(record) { metadata, error ->
                if (error == null) continuation.resume(metadata) else continuation.resumeWithException(error)
            }
        }
    }

    override fun close(): Unit = producer.close(closeTimeout)
}
