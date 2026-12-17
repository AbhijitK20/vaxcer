package org.vaxcer

import io.netty.channel.ChannelInboundHandler
import org.vaxcer.web.server.ServerConfig
import kotlin.time.Duration

/** A Vaxel that serves an additional protocol for the lifetime of the HTTP server. */
public interface NettyServerExtension {
    /** Prepare the protocol before the HTTP listener binds. */
    public fun start(config: ServerConfig)

    /** Report readiness after the HTTP listener has bound and all application workers have started. */
    public fun applicationReady() {}

    /** Return a new handler for the raw HTTP/2 stream frames, or null to leave this request to HTTP. */
    public fun handlerFor(contentType: String): ChannelInboundHandler? = null

    /** Stop accepting calls without waiting for active calls to finish. */
    public fun beginShutdown()

    /** Finish cleanup within the remaining HTTP shutdown budget. Also called after a failed start. */
    public fun stop(remaining: Duration)
}
