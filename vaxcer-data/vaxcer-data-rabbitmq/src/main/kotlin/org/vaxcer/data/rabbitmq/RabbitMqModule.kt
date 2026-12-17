package org.vaxcer.data.rabbitmq

import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.messaging.BrokerMessageSubscription
import org.vaxcer.messaging.MessageObserver
import org.vaxcer.messaging.MessagePublisher
import org.vaxcer.messaging.MessageSubscription
import org.vaxcer.messaging.SubscriptionStoppedObserver

public class RabbitMqModule : VaxcerModule {
    override val name: String = "rabbitmq"

    override fun configure(container: VaxelContainer): Unit = configure(container, javaClass.classLoader)

    internal fun configure(container: VaxelContainer, loader: ClassLoader) {
        val prefix = RabbitMqProperties.PREFIX
        if (!container.hasModuleProperty(name, "$prefix.uri")) return
        val properties = container.environment.bind<RabbitMqProperties>(prefix)
        container.register(VaxelDefinition("rabbitMqBroker", RabbitMqBroker::class, source = SOURCE) {
            RabbitMqBroker(properties)
        })
        container.register(VaxelDefinition("rabbitMqMessageCodec", RabbitMqMessageCodec::class, source = SOURCE) { resolver ->
            RabbitMqMessageCodec(if (tracingAvailable(loader)) OpenTelemetryPropagation.create(resolver) else null)
        })
        container.register(VaxelDefinition("rabbitMqPublisher", RabbitMqPublisher::class, fallbackFor = MessagePublisher::class, source = SOURCE) {
            RabbitMqPublisher(container.get<RabbitMqBroker>(), properties, container.get<RabbitMqMessageCodec>())
        })
        container.register(VaxelDefinition("rabbitMqConsumers", RabbitMqConsumers::class, source = SOURCE) {
            val kafkaEnabled = container.vaxelDefinitions.any { it.name == "kafkaConsumers" && it.source == "vaxcer-data-kafka" }
            val subscriptions = container.getAll<MessageSubscription>().filter {
                if (it is BrokerMessageSubscription) it.broker == name else !kafkaEnabled
            }
            RabbitMqConsumers(
                container.get<RabbitMqBroker>(), properties, subscriptions, container.get<RabbitMqMessageCodec>(),
                container.getAll<MessageObserver>(), container.getAll<SubscriptionStoppedObserver>(),
            )
        })
        container.register(VaxelDefinition("rabbitMqHealthIndicator", RabbitMqHealthIndicator::class, source = SOURCE) {
            RabbitMqHealthIndicator(container.get<RabbitMqConsumers>())
        })
    }

    private fun tracingAvailable(loader: ClassLoader): Boolean = try {
        Class.forName("io.opentelemetry.api.OpenTelemetry", false, loader)
        Class.forName("io.opentelemetry.extension.kotlin.ContextExtensionsKt", false, loader)
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    private companion object {
        const val SOURCE = "vaxcer-data-rabbitmq"
    }
}
