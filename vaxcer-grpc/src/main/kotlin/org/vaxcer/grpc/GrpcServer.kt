package org.vaxcer.grpc

import io.grpc.BindableService
import io.grpc.Metadata
import io.grpc.Server
import io.grpc.ServerCall
import io.grpc.ServerCallHandler
import io.grpc.ServerInterceptor
import io.grpc.health.v1.HealthCheckResponse.ServingStatus
import io.grpc.kotlin.CoroutineContextServerInterceptor
import io.grpc.netty.NettyServerBuilder
import io.grpc.protobuf.services.HealthStatusManager
import io.netty.channel.ChannelInboundHandler
import io.netty.channel.ChannelOption
import io.netty.channel.MultiThreadIoEventLoopGroup
import io.netty.channel.local.LocalAddress
import io.netty.channel.local.LocalIoHandler
import io.netty.channel.local.LocalServerChannel
import org.vaxcer.NettyServerExtension
import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator
import org.vaxcer.runtime.RequestContext
import org.vaxcer.startup.StartupInfo
import org.vaxcer.startup.StartupLogContributor
import org.vaxcer.web.server.ServerConfig
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration

/** Runs generated services on a dedicated socket or on the application's HTTP/2 listener. */
public class GrpcServer internal constructor(
    private val settings: GrpcProperties,
    private val services: List<BindableService>,
    private val interceptors: List<ServerInterceptor>,
    private val authorize: GrpcAuthorization?,
) : NettyServerExtension, HealthIndicator, StartupLogContributor {
    override val name: String = "grpc"
    private val health = HealthStatusManager()
    private var healthServices = emptyList<String>()
    private val address = LocalAddress("vaxcer-${UUID.randomUUID()}")
    private var localGroup: MultiThreadIoEventLoopGroup? = null
    @Volatile private var server: Server? = null

    /** The bound dedicated port. For a shared port, use the HTTP server's port. */
    public val port: Int
        get() {
            check(!settings.sharePort) { "Use the HTTP port when vaxcer.grpc.share-port is true" }
            return checkNotNull(server) { "The gRPC server has not started" }.port
        }

    override fun start(config: ServerConfig) {
        check(server == null) { "The gRPC server has already started" }
        val definitions = services.map { it.bindService() }
        val names = definitions.map { it.serviceDescriptor.name }
        require(names.distinct().size == names.size && "grpc.health.v1.Health" !in names) { "Duplicate gRPC service name" }
        val builder = if (settings.sharePort) {
            require(config.http2) { "vaxcer.grpc.share-port requires vaxcer.server.http2.enabled = true" }
            val group = MultiThreadIoEventLoopGroup(config.ioThreads, LocalIoHandler.newFactory())
            localGroup = group
            NettyServerBuilder.forAddress(address).channelType(LocalServerChannel::class.java)
                // Remove the gRPC transport's TCP default from local channels.
                .withChildOption(ChannelOption.SO_KEEPALIVE, null)
                .bossEventLoopGroup(group).workerEventLoopGroup(group)
        } else {
            NettyServerBuilder.forAddress(InetSocketAddress(settings.host, settings.port)).apply {
                settings.certificateChain?.let { useTransportSecurity(File(it), File(checkNotNull(settings.privateKey))) }
            }
        }
        definitions.forEach { builder.addService(it) }
        builder.addService(health.healthService)
        builder.intercept(CallContext(authorize))
        interceptors.asReversed().forEach { builder.intercept(it) }
        healthServices = names + HealthStatusManager.SERVICE_NAME_ALL_SERVICES
        healthServices.forEach { health.setStatus(it, ServingStatus.NOT_SERVING) }
        val instance = builder.build()
        server = instance
        instance.start()
    }

    override val id: String get() = name

    override fun message(info: StartupInfo): String? = when {
        info.port == null -> null
        settings.sharePort -> "gRPC sharing HTTP/2 port ${info.port}"
        else -> "gRPC listening on ${settings.host}:$port"
    }

    override fun applicationReady() {
        healthServices.forEach { health.setStatus(it, ServingStatus.SERVING) }
    }

    override fun handlerFor(contentType: String): ChannelInboundHandler? {
        val group = localGroup ?: return null
        return if (isGrpcContentType(contentType)) SharedGrpcStream(address, group) else null
    }

    override suspend fun check(): Health =
        if (server?.isShutdown == false) Health.up() else Health.down()

    override fun beginShutdown() {
        health.enterTerminalState()
        server?.shutdown()
    }

    override fun stop(remaining: Duration) {
        try {
            server?.let {
                if (!it.awaitTermination(remaining.inWholeNanoseconds, TimeUnit.NANOSECONDS)) it.shutdownNow()
            }
        } catch (_: InterruptedException) {
            server?.shutdownNow()
            Thread.currentThread().interrupt()
        } finally {
            localGroup?.shutdownGracefully(0, 2, TimeUnit.SECONDS)?.syncUninterruptibly()
        }
    }
}

internal fun isGrpcContentType(value: String): Boolean =
    value.equals("application/grpc", ignoreCase = true) ||
        value.startsWith("application/grpc+", ignoreCase = true) ||
        value.startsWith("application/grpc;", ignoreCase = true)

private class CallContext(private val authorize: GrpcAuthorization?) : ServerInterceptor {
    override fun <Req, Resp> interceptCall(
        call: ServerCall<Req, Resp>, headers: Metadata, next: ServerCallHandler<Req, Resp>,
    ): ServerCall.Listener<Req> {
        val request = RequestContext(UUID.randomUUID().toString())
        // gRPC invokes interceptors on its application executor. JWT key retrieval runs on Vaxcer's blocking pool.
        if (authorize != null) {
            val denied = runBlocking(request) { authorize(call.methodDescriptor.fullMethodName, headers) }
            if (denied != null) {
                call.close(denied, Metadata())
                return object : ServerCall.Listener<Req>() {}
            }
        }
        return object : CoroutineContextServerInterceptor() {
            override fun coroutineContext(call: ServerCall<*, *>, headers: Metadata): CoroutineContext = request
        }.interceptCall(call, headers, next)
    }
}
