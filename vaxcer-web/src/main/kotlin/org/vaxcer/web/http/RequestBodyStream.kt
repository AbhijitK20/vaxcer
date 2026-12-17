package org.vaxcer.web.http

import org.vaxcer.web.error.ResponseStatusException
import kotlinx.coroutines.flow.Flow
import java.io.ByteArrayOutputStream

/**
 * Incoming request body for a streaming route.
 *
 * - The stream can be collected only once.
 * - If the consumer is slow, the server pauses socket reads to limit buffered data.
 * - If a handler responds before consuming the full body, the server discards the rest and closes the connection after the response.
 * - If the client disconnects during collection, the stream throws `IOException`.
 */
public interface RequestBodyStream : Flow<ByteArray> {
    /** Value of the `Content-Length` header, or null for chunked transfer. */
    public val contentLength: Long?
}

/** Collects the full body for a streaming route. Throws a 413 response exception if the body exceeds [maxBytes]. */
public suspend fun RequestBodyStream.readAll(maxBytes: Long): ByteArray {
    contentLength?.let { if (it > maxBytes) throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Request body exceeds $maxBytes bytes") }
    val out = ByteArrayOutputStream()
    collect { chunk ->
        if (out.size().toLong() + chunk.size > maxBytes) throw ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Request body exceeds $maxBytes bytes")
        out.write(chunk)
    }
    return out.toByteArray()
}
