package io.vaxcer.data.kafka

import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.messaging.BrokerMessageSubscription
import io.vaxcer.messaging.MessageObserver
import io.vaxcer.messaging.MessagePublisher
import io.vaxcer.messaging.MessageSubscription
import io.vaxcer.messaging.SubscriptionLagObserver
import io.vaxcer.messaging.SubscriptionStoppedObserver

public class KafkaModule : VaxcerModule {
    override val name: String = "kafka"

    override fun configure(container: VaxelContainer) {
        if (!container.environment.containsKey("vaxcer.data.kafka.bootstrap-servers")) return
        val properties = container.environment.bind<KafkaProperties>("vaxcer.data.kafka")
        container.register(VaxelDefinition("kafkaPublisher", KafkaPublisher::class, fallbackFor = MessagePublisher::class, source = "vaxcer-data-kafka") {
            KafkaPublisher(properties)
        })
        container.register(VaxelDefinition("kafkaTopicInspector", KafkaTopicInspector::class, source = "vaxcer-data-kafka") {
            KafkaTopicInspector(properties)
        })
        container.register(VaxelDefinition("kafkaConsumers", KafkaConsumers::class, source = "vaxcer-data-kafka") {
            val subscriptions = container.getAll<KafkaSubscription>() + container.getAll<MessageSubscription>()
                .filter { it !is BrokerMessageSubscription || it.broker == name }.map(::MessageListener)
            KafkaConsumers(
                properties, subscriptions, container.getAll<MessageObserver>(),
                container.getAll<SubscriptionLagObserver>(), container.getAll<SubscriptionStoppedObserver>(),
                container.get<KafkaTopicInspector>()::topicId,
            )
        })
    }
}
