package org.vaxcer.grpc

import io.grpc.BindableService
import io.grpc.ServerInterceptor
import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.core.sortedByOrder
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Configuration for the server and named clients under `vaxcer.grpc`. */
public data class GrpcProperties(
    val enabled: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 9090,
    val sharePort: Boolean = false,
    val certificateChain: String? = null,
    val privateKey: String? = null,
    val client: Map<String, GrpcClientProperties> = emptyMap(),
) {
    init {
        require(host.isNotBlank()) { "vaxcer.grpc.host must be nonblank" }
        require(port in 0..65535) { "vaxcer.grpc.port must be between 0 and 65535" }
        require((certificateChain == null) == (privateKey == null)) {
            "Set both vaxcer.grpc.certificate-chain and vaxcer.grpc.private-key for TLS"
        }
        require(!sharePort || certificateChain == null) { "Shared gRPC uses the HTTP server's TLS settings" }
    }
}

/** A named channel uses TLS unless the application explicitly requests plaintext. */
public data class GrpcClientProperties(
    val target: String,
    val plaintext: Boolean = false,
    val deadline: Duration = 10.seconds,
) {
    init {
        require(target.isNotBlank()) { "The gRPC client target must be nonblank" }
        require(deadline.isFinite() && deadline.isPositive()) { "The gRPC client deadline must be finite and positive" }
    }
}

public class GrpcModule : VaxcerModule {
    override val name: String = "grpc"

    override fun configure(container: VaxelContainer) {
        val env = container.environment
        val serverEnabled = env.property<Boolean>("vaxcer.grpc.enabled") == true
        if (!serverEnabled && !env.containsKey("vaxcer.grpc.client")) return
        if (env.property<Boolean>("vaxcer.metrics.enabled") == true && available("io.prometheus.metrics.core.metrics.Histogram")) {
            container.register(VaxelDefinition("grpcMetrics", GrpcMetrics::class) { GrpcMetrics.create(container) })
        }
        if (env.property<Boolean>("vaxcer.tracing.enabled") == true && available("io.opentelemetry.extension.kotlin.ContextExtensionsKt")) {
            container.register(VaxelDefinition("grpcTracing", GrpcTracing::class) { GrpcTracing.create(container) })
        }
        if (!serverEnabled) return
        val properties = env.bind<GrpcProperties>("vaxcer.grpc")
        container.register(VaxelDefinition("grpcServer", GrpcServer::class, source = "vaxcer-grpc") {
            val auth = if (env.property<Boolean>("vaxcer.security.enabled") == true) {
                check(available("org.vaxcer.security.JwtRouteAccess")) { "gRPC JWT authentication requires vaxcer-security" }
                grpcAuthorization(container)
            } else null
            GrpcServer(properties, container.getAll<BindableService>(), container.getAll<ServerInterceptor>().sortedByOrder(), auth)
        })
    }

    private fun available(type: String): Boolean = try {
        Class.forName(type, false, javaClass.classLoader)
        true
    } catch (_: ClassNotFoundException) {
        false
    }
}
