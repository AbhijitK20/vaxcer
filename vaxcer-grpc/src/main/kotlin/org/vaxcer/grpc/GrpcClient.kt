package org.vaxcer.grpc

import io.grpc.CallOptions
import io.grpc.Channel
import io.grpc.ClientCall
import io.grpc.ClientInterceptor
import io.grpc.Deadline
import io.grpc.ManagedChannel
import io.grpc.MethodDescriptor
import io.grpc.netty.NettyChannelBuilder
import io.grpc.stub.AbstractStub
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.core.sortedByOrder
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass
import kotlin.time.Duration

/** Register a generated stub as a Vaxel. Settings come from `vaxcer.grpc.client.<name>`. */
public inline fun <reified S : AbstractStub<S>> VaxelContainer.grpcClient(name: String, noinline factory: (Channel) -> S) {
    registerGrpcClient(name, S::class, factory)
}

@PublishedApi
internal fun <S : AbstractStub<S>> VaxelContainer.registerGrpcClient(name: String, type: KClass<S>, factory: (Channel) -> S) {
    require(name.isNotBlank() && '.' !in name) { "A gRPC client name must be a single nonblank configuration key" }
    val channelName = "${name}GrpcChannel"
    register(VaxelDefinition(channelName, GrpcChannel::class, source = "vaxcer-grpc") {
        val settings = environment.bind<GrpcClientProperties>("vaxcer.grpc.client.$name")
        val builder = NettyChannelBuilder.forTarget(settings.target)
        if (settings.plaintext) builder.usePlaintext()
        // gRPC invokes the last registered interceptor first.
        builder.intercept(getAll<ClientInterceptor>().sortedByOrder().asReversed())
        builder.intercept(CallDeadline(settings.deadline))
        GrpcChannel(builder.build())
    })
    register(VaxelDefinition(name, type, source = "vaxcer-grpc") { factory(get<GrpcChannel>(channelName).channel) })
}

private class GrpcChannel(val channel: ManagedChannel) : AutoCloseable {
    override fun close() {
        channel.shutdown()
        try {
            if (!channel.awaitTermination(5, TimeUnit.SECONDS)) channel.shutdownNow()
        } catch (_: InterruptedException) {
            channel.shutdownNow()
            Thread.currentThread().interrupt()
        }
    }
}

/** A stub is a singleton. Compute an absolute deadline only when a new call starts. */
internal class CallDeadline(private val timeout: Duration) : ClientInterceptor {
    fun options(options: CallOptions): CallOptions {
        val limit = Deadline.after(timeout.inWholeNanoseconds, TimeUnit.NANOSECONDS)
        return options.withDeadline(options.deadline?.minimum(limit) ?: limit)
    }

    override fun <Req : Any?, Resp : Any?> interceptCall(
        method: MethodDescriptor<Req, Resp>, callOptions: CallOptions, next: Channel,
    ): ClientCall<Req, Resp> = next.newCall(method, options(callOptions))
}
