package org.vaxcer.web.http

import java.util.concurrent.atomic.AtomicLong

/** Selects and propagates request IDs for one server or test client. */
public class RequestIds {
    private val counter = AtomicLong()
    private val prefix = Integer.toHexString((System.nanoTime() xor System.currentTimeMillis()).toInt())

    /** Accepts a bounded ID safe for logs and response headers. Generates one for missing or invalid input. */
    public fun select(headers: HttpHeaders): String {
        return headers[HEADER]?.takeIf { id ->
            id.length in 1..128 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' || it == ':' }
        } ?: "$prefix-${counter.incrementAndGet()}"
    }

    /** Preserves an ID supplied by the handler. */
    public fun setIfAbsent(headers: HttpHeaders, requestId: String) {
        if (HEADER !in headers) headers[HEADER] = requestId
    }

    private companion object {
        const val HEADER = "X-Request-Id"
    }
}
