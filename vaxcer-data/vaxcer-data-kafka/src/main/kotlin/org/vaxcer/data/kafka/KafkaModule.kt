package org.vaxcer.data.kafka

import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.messaging.BrokerMessageSubscription
import org.vaxcer.messaging.MessageObserver
import org.vaxcer.messaging.MessagePublisher
import org.vaxcer.messaging.MessageSubscription
import org.vaxcer.messaging.SubscriptionLagObserver
import org.vaxcer.messaging.SubscriptionStoppedObserver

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
