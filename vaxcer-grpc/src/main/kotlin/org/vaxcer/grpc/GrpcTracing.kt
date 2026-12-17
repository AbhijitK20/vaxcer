package org.vaxcer.grpc

import io.grpc.CallOptions
import io.grpc.Channel
import io.grpc.ClientCall
import io.grpc.ClientInterceptor
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.ServerCall
import io.grpc.kotlin.CoroutineContextServerInterceptor
import io.opentelemetry.api.GlobalOpenTelemetry
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
import io.opentelemetry.context.Context
import io.opentelemetry.context.propagation.TextMapGetter
import io.opentelemetry.context.propagation.TextMapPropagator
import io.opentelemetry.extension.kotlin.asContextElement
import org.vaxcer.core.container.VaxelContainer
import kotlin.coroutines.CoroutineContext

internal class GrpcTracing(private val propagator: TextMapPropagator) : CoroutineContextServerInterceptor(), ClientInterceptor {
    override fun coroutineContext(call: ServerCall<*, *>, headers: Metadata): CoroutineContext =
        propagator.extract(Context.root(), headers, Getter).asContextElement()

    override fun <Req, Resp> interceptCall(
        method: MethodDescriptor<Req, Resp>, callOptions: CallOptions, next: Channel,
    ): ClientCall<Req, Resp> {
        val context = Context.current()
        return object : SimpleForwardingClientCall<Req, Resp>(next.newCall(method, callOptions)) {
            override fun start(responseListener: Listener<Resp>, headers: Metadata) {
                propagator.inject(context, headers) { carrier, key, value ->
                    val field = Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER)
                    carrier?.discardAll(field)
                    carrier?.put(field, value)
                }
                super.start(responseListener, headers)
            }
        }
    }

    private object Getter : TextMapGetter<Metadata> {
        override fun get(carrier: Metadata?, key: String): String? =
            getAll(carrier, key).let { if (it.hasNext()) it.next() else null }

        override fun getAll(carrier: Metadata?, key: String): Iterator<String> =
            carrier?.getAll(Metadata.Key.of(key, Metadata.ASCII_STRING_MARSHALLER))?.iterator() ?: emptyList<String>().iterator()
    }

    companion object {
        fun create(container: VaxelContainer): GrpcTracing {
            val telemetry = container.getOrNull<OpenTelemetry>() ?: GlobalOpenTelemetry.get()
            val configured = telemetry.propagators.textMapPropagator
            return GrpcTracing(if (configured == TextMapPropagator.noop()) W3CTraceContextPropagator.getInstance() else configured)
        }
    }
}
