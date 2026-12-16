package io.vaxcer.data.rabbitmq

import io.opentelemetry.api.GlobalOpenTelemetry
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.propagation.TextMapPropagator
import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.InjectionPoint
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.messaging.BrokerMessageSubscription
import io.vaxcer.messaging.MessageObserver
import io.vaxcer.messaging.MessagePublisher
import io.vaxcer.messaging.MessageSubscription
import io.vaxcer.messaging.SubscriptionStoppedObserver

public class RabbitMqModule : VaxcerModule {
    override val name: String = "rabbitmq"

    override fun configure(container: VaxelContainer) {
        val prefix = RabbitMqProperties.PREFIX
        if (!container.hasModuleProperty(name, "$prefix.uri")) return
        val properties = container.environment.bind<RabbitMqProperties>(prefix)
        container.register(VaxelDefinition("rabbitMqBroker", RabbitMqBroker::class, source = SOURCE) {
            RabbitMqBroker(properties)
        })
        container.register(VaxelDefinition("rabbitMqMessageCodec", RabbitMqMessageCodec::class, source = SOURCE) { resolver ->
            val telemetry = resolver.resolve(InjectionPoint(OpenTelemetry::class, optional = true)) ?: GlobalOpenTelemetry.getOrNoop()
            val configured = telemetry.propagators.textMapPropagator
            val propagator = if (configured == TextMapPropagator.noop()) W3CTraceContextPropagator.getInstance() else configured
            RabbitMqMessageCodec(propagator)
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
            RabbitMqHealthIndicator(container.get<RabbitMqBroker>(), container.get<RabbitMqConsumers>())
        })
    }

    private companion object {
        const val SOURCE = "vaxcer-data-rabbitmq"
    }
}
