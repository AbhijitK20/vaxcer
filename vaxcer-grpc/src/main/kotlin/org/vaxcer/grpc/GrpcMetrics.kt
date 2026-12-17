package org.vaxcer.grpc

import io.grpc.CallOptions
import io.grpc.Channel
import io.grpc.ClientCall
import io.grpc.ClientInterceptor
import io.grpc.ForwardingClientCall.SimpleForwardingClientCall
import io.grpc.ForwardingClientCallListener.SimpleForwardingClientCallListener
import io.grpc.ForwardingServerCall.SimpleForwardingServerCall
import io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener
import io.grpc.Metadata
import io.grpc.MethodDescriptor
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.Status
import io.prometheus.metrics.core.metrics.Histogram
import io.prometheus.metrics.model.registry.PrometheusRegistry
import org.vaxcer.core.container.VaxelContainer
import java.util.concurrent.atomic.AtomicBoolean

internal class GrpcMetrics(private val registry: PrometheusRegistry) : ServerInterceptor, ClientInterceptor, AutoCloseable {
    private val duration = Histogram.builder().name("vaxcer_grpc_call_duration_seconds")
        .help("Time to complete a gRPC call, including all streamed messages.")
        .labelNames("side", "method", "status").register(registry)

    override fun <Req, Resp> interceptCall(
        call: ServerCall<Req, Resp>, headers: Metadata, next: ServerCallHandler<Req, Resp>,
    ): ServerCall.Listener<Req> {
        val record = timer("server", call.methodDescriptor.fullMethodName)
        val wrapped = object : SimpleForwardingServerCall<Req, Resp>(call) {
            override fun close(status: Status, trailers: Metadata) {
                record(status)
                super.close(status, trailers)
            }
        }
        return object : SimpleForwardingServerCallListener<Req>(next.startCall(wrapped, headers)) {
            override fun onCancel() {
                record(Status.CANCELLED)
                super.onCancel()
            }
        }
    }

    override fun <Req, Resp> interceptCall(
        method: MethodDescriptor<Req, Resp>, callOptions: CallOptions, next: Channel,
    ): ClientCall<Req, Resp> = object : SimpleForwardingClientCall<Req, Resp>(next.newCall(method, callOptions)) {
        override fun start(responseListener: Listener<Resp>, headers: Metadata) {
            val record = timer("client", method.fullMethodName)
            super.start(object : SimpleForwardingClientCallListener<Resp>(responseListener) {
                override fun onClose(status: Status, trailers: Metadata) {
                    record(status)
                    super.onClose(status, trailers)
                }
            }, headers)
        }
    }

    private fun timer(side: String, method: String): (Status) -> Unit {
        val started = System.nanoTime()
        val recorded = AtomicBoolean()
        return { status ->
            if (recorded.compareAndSet(false, true)) {
                duration.labelValues(side, method, status.code.name).observe((System.nanoTime() - started) / 1e9)
            }
        }
    }

    override fun close() {
        registry.unregister(duration)
    }

    companion object {
        fun create(container: VaxelContainer): GrpcMetrics = GrpcMetrics(container.get<PrometheusRegistry>())
    }
}
