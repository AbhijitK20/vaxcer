package org.vaxcer.data.rabbitmq

import io.opentelemetry.api.GlobalOpenTelemetry
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import io.opentelemetry.context.propagation.TextMapGetter
import io.opentelemetry.context.propagation.TextMapPropagator
import io.opentelemetry.extension.kotlin.asContextElement
import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelResolver
import kotlin.coroutines.CoroutineContext

/** Keeps OpenTelemetry types out of the message codec and the delivery loop. */
internal class OpenTelemetryPropagation(
    private val propagator: TextMapPropagator = W3CTraceContextPropagator.getInstance(),
) : RabbitMqPropagation {
    override fun inject(headers: MutableMap<String, Any?>) {
        propagator.inject(Context.current(), headers) { carrier, key, value -> carrier?.set(key, value) }
    }

    override fun extract(headers: Map<String, Any?>?): CoroutineContext =
        propagator.extract(Context.root(), headers, HeaderGetter).asContextElement()

    private object HeaderGetter : TextMapGetter<Map<String, Any?>> {
        override fun get(carrier: Map<String, Any?>?, key: String): String? =
            getAll(carrier, key).let { if (it.hasNext()) it.next() else null }

        override fun getAll(carrier: Map<String, Any?>?, key: String): Iterator<String> {
            val value = carrier?.get(key) ?: return emptyList<String>().iterator()
            val entries = if (value is List<*>) value else listOf(value)
            return entries.asSequence().mapNotNull { headerBytes(it)?.decodeToString() }.iterator()
        }
    }

    companion object {
        fun create(resolver: VaxelResolver): OpenTelemetryPropagation? {
            val telemetry = resolver.resolve(InjectionPoint(OpenTelemetry::class, optional = true)) ?: try {
                GlobalOpenTelemetry.getOrNoop()
            } catch (_: NoSuchMethodError) {
                // Older APIs only offer get(), which would initialize the global instance.
                return null
            }
            val configured = telemetry.propagators.textMapPropagator
            return if (configured == TextMapPropagator.noop()) OpenTelemetryPropagation() else OpenTelemetryPropagation(configured)
        }
    }
}
