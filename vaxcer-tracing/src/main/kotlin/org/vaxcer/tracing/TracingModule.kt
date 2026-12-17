package org.vaxcer.tracing

import io.opentelemetry.api.GlobalOpenTelemetry
import io.opentelemetry.api.OpenTelemetry
import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.core.container.VaxelResolver

/**
 * Registers [TracingFilter] and [TracingClientInterceptor] when `vaxcer.tracing.enabled` is true.
 * Uses an [OpenTelemetry] Vaxel if the application registers one, otherwise [GlobalOpenTelemetry],
 * which the OpenTelemetry Java agent or SDK autoconfiguration sets up.
 */
public class TracingModule : VaxcerModule {
    override val name: String = "tracing"

    override fun configure(container: VaxelContainer) {
        if (container.environment.property<Boolean>("vaxcer.tracing.enabled") != true) return
        container.register(VaxelDefinition("tracingFilter", TracingFilter::class, source = "vaxcer-tracing") { resolver ->
            TracingFilter(openTelemetry(resolver))
        })
        container.register(VaxelDefinition("tracingClientInterceptor", TracingClientInterceptor::class, source = "vaxcer-tracing") { resolver ->
            TracingClientInterceptor(openTelemetry(resolver))
        })
    }

    private fun openTelemetry(resolver: VaxelResolver): OpenTelemetry =
        resolver.resolve(InjectionPoint(OpenTelemetry::class, optional = true)) ?: GlobalOpenTelemetry.get()
}
