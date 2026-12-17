package org.vaxcer.grpc

import io.grpc.Metadata
import io.grpc.Status
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.runtime.BlockingWorkerRejectedException
import org.vaxcer.security.JwtRouteAccess
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpStatus

internal typealias GrpcAuthorization = suspend (String, Metadata) -> Status?

/** Use the same exact method and path as the HTTP/2 request, including for the health service. */
internal fun grpcAuthorization(container: VaxelContainer): GrpcAuthorization {
    val policy = checkNotNull(container.getOrNull<JwtRouteAccess>()) { "gRPC JWT authentication requires a JwtRouteAccess Vaxel" }
    val key = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)
    return { method, headers ->
        try {
            when (policy.authorize(HttpMethod.POST, "/$method", headers.getAll(key)?.toList().orEmpty())) {
                null -> null
                HttpStatus.UNAUTHORIZED -> Status.UNAUTHENTICATED
                else -> Status.PERMISSION_DENIED
            }
        } catch (_: BlockingWorkerRejectedException) {
            Status.UNAVAILABLE
        } catch (_: ResponseStatusException) {
            Status.UNAVAILABLE
        }
    }
}
