package io.vaxcer.web.mvc

import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.http.MediaTypes
import io.vaxcer.web.http.ResponseEntity
import io.vaxcer.web.http.ServerSentEvent
import io.vaxcer.web.http.isNdjson
import io.vaxcer.web.http.varyBy
import io.vaxcer.web.json.JsonCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlin.reflect.KClass
import kotlin.reflect.KType

/**
 * Converts a handler return value into an HTTP response.
 *
 * - `HttpResponse` is returned directly.
 * - `ResponseEntity` supplies the status and headers. Its body follows the rules below.
 * - `Unit` or null produces an empty body.
 * - `String` uses text/plain, `ByteArray` uses application/octet-stream, and other values use JSON.
 * - A stream uses the response's declared media type. Otherwise [ServerSentEvent] elements use SSE,
 *   and other streams use a supported format from Accept or their element type's default.
 */
internal class ReturnValueWriter(
    private val codec: JsonCodec,
    private val defaultStatus: HttpStatus,
    returnType: KType,
) {
    private val returnsUnit = returnType.classifier == Unit::class

    /** The element type X in `Flow<X>` or `ResponseEntity<Flow<X>>`. */
    private val elementType: KClass<*>? = run {
        val bodyType = if (returnType.classifier == ResponseEntity::class) {
            returnType.arguments.firstOrNull()?.type
        } else {
            returnType
        }
        if (bodyType?.classifier == Flow::class) bodyType.arguments.firstOrNull()?.type?.classifier as? KClass<*> else null
    }
    private val defaultStreamType = when (elementType) {
        ServerSentEvent::class -> SSE
        String::class -> TEXT
        ByteArray::class -> OCTET
        else -> JsonCodec.CONTENT_TYPE
    }

    fun write(value: Any?, request: HttpRequest): HttpResponse = when {
        value is HttpResponse -> value
        value is ResponseEntity<*> -> body(value.body, value.status, value.headers.copy(), request)
        returnsUnit -> HttpResponse(defaultStatus)
        else -> body(value, defaultStatus, HttpHeaders(), request)
    }

    private fun body(value: Any?, status: HttpStatus, headers: HttpHeaders, request: HttpRequest): HttpResponse {
        if (value == null || value == Unit || status.code == 204 || status.code == 304) {
            return HttpResponse(status, headers)
        }
        if (value is Flow<*>) return stream(value, status, headers, request)
        val (contentType, bytes) = when (value) {
            is String -> TEXT to value.toByteArray(Charsets.UTF_8)
            is ByteArray -> OCTET to value
            else -> JsonCodec.CONTENT_TYPE to codec.write(value)
        }
        if (HttpHeaders.CONTENT_TYPE !in headers) headers[HttpHeaders.CONTENT_TYPE] = contentType
        return HttpResponse(status, headers, bytes)
    }

    private fun stream(source: Flow<*>, status: HttpStatus, headers: HttpHeaders, request: HttpRequest): HttpResponse {
        val contentType = headers[HttpHeaders.CONTENT_TYPE] ?: if (defaultStreamType == SSE) SSE else {
            headers.varyBy(HttpHeaders.ACCEPT)
            preferredStreamType(request.headers.getAll(HttpHeaders.ACCEPT))
        }
        val format = when {
            contentType.substringBefore(';').trim().equals(SSE, ignoreCase = true) -> SSE
            isNdjson(contentType) -> NDJSON
            JsonCodec.isJson(contentType) -> JsonCodec.CONTENT_TYPE
            else -> defaultStreamType
        }
        val chunks = when (format) {
            SSE -> {
                if ("Cache-Control" !in headers) headers["Cache-Control"] = "no-cache"
                if ("X-Accel-Buffering" !in headers) headers["X-Accel-Buffering"] = "no"
                source.map { sse(it) }
            }
            NDJSON -> source.map { codec.write(it) + NEWLINE }
            TEXT -> source.map { (it as String).toByteArray(Charsets.UTF_8) }
            OCTET -> source.map { it as ByteArray }
            else -> jsonArray(source)
        }
        headers[HttpHeaders.CONTENT_TYPE] = contentType
        return HttpResponse(status, headers, stream = chunks)
    }

    private fun preferredStreamType(accept: List<String>): String {
        var chosen = defaultStreamType
        var highest = 0.0
        for (line in accept) {
            for (range in mediaRanges(line)) {
                val type = range.substringBefore(';').trim().lowercase()
                val supported = when {
                    type == defaultStreamType.substringBefore(';') -> defaultStreamType
                    type == SSE || type == JsonCodec.CONTENT_TYPE || isNdjson(type) -> type
                    else -> continue
                }
                val weight = MediaTypes.parameter(range, "q")
                val quality = if (weight == null) 1.0 else weight.toDoubleOrNull() ?: continue
                if (quality > highest && quality <= 1.0) {
                    highest = quality
                    chosen = supported
                }
            }
        }
        return chosen
    }

    /** A comma inside a quoted media parameter belongs to that parameter. */
    private fun mediaRanges(line: String): Sequence<String> = sequence {
        var start = 0
        var quoted = false
        var i = 0
        while (i < line.length) {
            when (line[i]) {
                '\\' -> if (quoted) i++
                '"' -> quoted = !quoted
                ',' -> if (!quoted) {
                    yield(line.substring(start, i))
                    start = i + 1
                }
            }
            i++
        }
        yield(line.substring(start))
    }

    private fun jsonArray(source: Flow<*>): Flow<ByteArray> = flow {
        var first = true
        source.collect { item ->
            emit((if (first) OPEN else COMMA) + codec.write(item))
            first = false
        }
        emit(if (first) EMPTY_ARRAY else CLOSE)
    }

    private fun sse(item: Any?): ByteArray {
        val event = item as? ServerSentEvent<*> ?: ServerSentEvent(item)
        val out = StringBuilder()
        event.comment?.lines()?.forEach { out.append(':').append(it).append('\n') }
        event.id?.let { out.append("id:").append(it.singleLine()).append('\n') }
        event.event?.let { out.append("event:").append(it.singleLine()).append('\n') }
        event.retry?.let { out.append("retry:").append(it.inWholeMilliseconds).append('\n') }
        event.data?.let { data ->
            val text = if (data is String) data else String(codec.write(data), Charsets.UTF_8)
            text.lines().forEach { out.append("data:").append(it).append('\n') }
        }
        out.append('\n')
        return out.toString().toByteArray(Charsets.UTF_8)
    }

    private fun String.singleLine() = replace('\n', ' ').replace('\r', ' ')

    private companion object {
        const val TEXT = "text/plain; charset=UTF-8"
        const val OCTET = "application/octet-stream"
        const val SSE = "text/event-stream"
        const val NDJSON = "application/x-ndjson"
        val NEWLINE = byteArrayOf('\n'.code.toByte())
        val OPEN = "[".toByteArray()
        val COMMA = ",".toByteArray()
        val CLOSE = "]".toByteArray()
        val EMPTY_ARRAY = "[]".toByteArray()
    }
}
