package org.vaxcer.web.client

import org.vaxcer.web.http.ServerSentEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Decodes UTF-8 server-sent events across chunk boundaries. [limit] bounds the bytes of each event,
 * excluding line endings. Stops collecting the source when the consumer cancels.
 */
public fun Flow<ByteArray>.sseEvents(limit: Long): Flow<ServerSentEvent<String>> = flow {
    require(limit > 0) { "The SSE event size limit must be positive" }
    val line = ByteArrayOutputStream()
    val data = StringBuilder()
    var firstLine = true
    var afterCr = false
    var bytes = 0L
    var name: String? = null
    var lastId: String? = null
    var retry: Duration? = null

    fun append(chunk: ByteArray, start: Int, end: Int) {
        bytes += end - start
        if (bytes > limit) throw IOException("SSE event exceeds $limit bytes")
        line.write(chunk, start, end - start)
    }

    suspend fun endLine() {
        val text = line.toString(Charsets.UTF_8).let { if (firstLine) it.removePrefix("\uFEFF") else it }
        line.reset()
        firstLine = false
        if (text.isEmpty()) {
            // A data field appends a newline even when the field value is empty.
            if (data.isNotEmpty()) {
                emit(ServerSentEvent(data.substring(0, data.lastIndex), name, lastId, retry))
                data.clear()
                retry = null
            }
            name = null
            bytes = 0
            return
        }
        if (text.startsWith(':')) return
        val value = text.substringAfter(':', "").removePrefix(" ")
        when (text.substringBefore(':')) {
            "data" -> data.append(value).append('\n')
            "event" -> name = value
            "id" -> if ('\u0000' !in value) lastId = value
            "retry" -> if (value.all { it in '0'..'9' }) value.toLongOrNull()?.let { retry = it.milliseconds }
        }
    }

    collect { chunk ->
        var start = 0
        for (index in chunk.indices) {
            val cr = chunk[index] == '\r'.code.toByte()
            val lf = chunk[index] == '\n'.code.toByte()
            if (cr || lf) {
                if (!lf || !afterCr) {
                    append(chunk, start, index)
                    endLine()
                }
                start = index + 1
            }
            afterCr = cr
        }
        append(chunk, start, chunk.size)
    }
    // SSE only dispatches an event at a blank line. Drop a partial event at EOF.
}
