package org.vaxcer.netty

import io.netty.handler.codec.http.HttpVersion
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.RequestBodyStream

/** Holds copies of the Netty request data that remain valid after the original ByteBuf is released. */
internal class NettyHttpRequest(
    val protocolVersion: HttpVersion,
    override val method: HttpMethod,
    override val path: String,
    override val headers: HttpHeaders,
    override val queryParameters: Map<String, List<String>>,
    override val pathVariables: Map<String, String>,
    override val body: ByteArray,
    override val bodyStream: RequestBodyStream? = null,
    override val remoteAddress: String? = null,
    override val scheme: String = "http",
) : HttpRequest {
    override val cookies: Map<String, String> by lazy { super.cookies }

    override fun toString(): String = "$method $path"
}
