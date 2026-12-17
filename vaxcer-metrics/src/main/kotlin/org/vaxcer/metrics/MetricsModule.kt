package org.vaxcer.metrics

import io.prometheus.metrics.instrumentation.jvm.JvmGarbageCollectorMetrics
import io.prometheus.metrics.instrumentation.jvm.JvmMemoryMetrics
import io.prometheus.metrics.instrumentation.jvm.JvmThreadsMetrics
import io.prometheus.metrics.model.registry.PrometheusRegistry
import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

public class MetricsModule : VaxcerModule {
    override val name: String = "metrics"

    override fun configure(container: VaxelContainer) {
        val env = container.environment
        if (env.property<Boolean>("vaxcer.metrics.enabled") != true) return

        // Give each application its own registry so restarts do not register JVM collectors or custom metrics twice.
        val registry = PrometheusRegistry()
        container.registerInstance("prometheusRegistry", registry)
        container.register(VaxelDefinition("vaxcerMetrics", VaxcerMetrics::class) {
            if (env.property<Boolean>("vaxcer.metrics.jvm") != false) {
                JvmMemoryMetrics.builder().register(registry)
                JvmThreadsMetrics.builder().register(registry)
                JvmGarbageCollectorMetrics.builder().register(registry)
            }
            VaxcerMetrics(
                registry,
                env.getOrDefault("vaxcer.metrics.path", "/metrics"),
                env.property<Duration>("vaxcer.metrics.event-loop-lag-interval") ?: 1.seconds,
            )
        })
    }
}
