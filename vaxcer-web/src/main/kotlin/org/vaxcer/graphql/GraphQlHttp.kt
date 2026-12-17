package org.vaxcer.graphql

import graphql.ErrorType
import graphql.ExecutionResult
import org.vaxcer.web.error.BindingException
import org.vaxcer.web.http.HttpHeader
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.json.JsonCodec

internal const val GRAPHQL_JSON = "application/graphql-response+json"
internal const val LEGACY_JSON = "application/json"

internal data class GraphQlRequest(
    val query: String,
    val operationName: String?,
    val variables: Map<String, Any?>,
    val extensions: Map<String, Any?>,
) {
    companion object {
        fun from(value: Any?): GraphQlRequest {
            val body = value as? Map<*, *> ?: invalid("GraphQL request must be an object")
            val query = body["query"] as? String ?: invalid("GraphQL request must include a string query")
            val name = body["operationName"]?.let { it as? String ?: invalid("GraphQL operationName must be a string") }
            return GraphQlRequest(
                query, name, objectValue("variables", body["variables"]), objectValue("extensions", body["extensions"]),
            )
        }

        @Suppress("UNCHECKED_CAST")
        private fun objectValue(name: String, value: Any?): Map<String, Any?> = when (value) {
            null -> emptyMap()
            is Map<*, *> -> value as Map<String, Any?>
            else -> invalid("GraphQL $name must be an object")
        }

        private fun invalid(message: String): Nothing = throw InvalidGraphQlRequest(message)
    }
}

internal class InvalidGraphQlRequest(override val message: String) : Exception(message)

internal class GraphQlHttp(private val engine: GraphQlEngine, private val codec: JsonCodec) {
    suspend fun handle(request: HttpRequest): HttpResponse {
        val media = negotiateGraphQlMedia(request.headers.getAll(HttpHeader.ACCEPT))
            ?: return HttpResponse(HttpStatus.valueOf(406), HttpHeaders.of("Vary" to "Accept"))
        val get = request.method == HttpMethod.GET || request.method == HttpMethod.HEAD
        if (!get && request.headers[HttpHeader.CONTENT_TYPE]?.substringBefore(';')?.trim()?.equals(LEGACY_JSON, ignoreCase = true) != true) {
            return error(media, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Use Content-Type: application/json")
        }
        val operation = try {
            GraphQlRequest.from(if (get) readQuery(request) else readJson(request.body))
        } catch (error: InvalidGraphQlRequest) {
            return error(media, HttpStatus.UNPROCESSABLE_ENTITY, error.message)
        } catch (_: BindingException) {
            return error(media, HttpStatus.BAD_REQUEST, "Invalid JSON in GraphQL request")
        }
        return engine.execute(request, operation, if (get) GraphQlTransport.GET else GraphQlTransport.POST) { result, _ ->
            val status = statusOf(result)
            val response = respond(media, status, result.toSpecification())
            if (status == HttpStatus.METHOD_NOT_ALLOWED) response.headers[HttpHeader.ALLOW] = "POST"
            response
        }
    }

    private fun readQuery(request: HttpRequest): Map<String, Any?> {
        fun param(name: String): String? {
            val values = request.queryParameters[name].orEmpty()
            if (values.size > 1) throw InvalidGraphQlRequest("Only one GraphQL $name parameter is allowed")
            return values.firstOrNull()
        }
        fun optional(name: String): String? = param(name)?.takeIf(String::isNotEmpty)
        return mapOf(
            "query" to param("query"),
            "operationName" to optional("operationName"),
            "variables" to optional("variables")?.let { readJson(it.toByteArray(Charsets.UTF_8)) },
            "extensions" to optional("extensions")?.let { readJson(it.toByteArray(Charsets.UTF_8)) },
        )
    }

    private fun readJson(bytes: ByteArray): Any? = codec.read(bytes, Any::class.java)

    private fun error(media: String, status: HttpStatus, message: String): HttpResponse =
        respond(media, status, mapOf("errors" to listOf(mapOf("message" to message))))

    private fun respond(media: String, status: HttpStatus, body: Any): HttpResponse {
        // Only successful responses can use the legacy media type without ambiguity with intermediary errors.
        val contentType = if (status.code in 200..299) media else GRAPHQL_JSON
        return HttpResponse(
            status,
            HttpHeaders.of(HttpHeaders.CONTENT_TYPE to "$contentType; charset=utf-8", "Vary" to "Accept", "Cache-Control" to "no-store"),
            codec.write(body),
        )
    }

    private fun statusOf(result: ExecutionResult): HttpStatus {
        val type = result.errors.firstOrNull()?.errorType
        return when {
            type == GraphQlTransportError.MUTATION_REQUIRES_POST -> HttpStatus.METHOD_NOT_ALLOWED
            type == GraphQlTransportError.SUBSCRIPTION_REQUIRES_WEBSOCKET -> HttpStatus.BAD_REQUEST
            result.errors.isEmpty() -> HttpStatus.OK
            result.isDataPresent -> HttpStatus(294, "Partial Success")
            type == ErrorType.InvalidSyntax -> HttpStatus.BAD_REQUEST
            else -> HttpStatus.UNPROCESSABLE_ENTITY
        }
    }
}

/** An explicit media range takes precedence over a wildcard, even when its quality is zero. */
internal fun negotiateGraphQlMedia(headers: List<String>): String? {
    if (headers.isEmpty()) return GRAPHQL_JSON
    val ranges = headers.flatMap { header -> header.split(',').mapNotNull(AcceptRange::parse) }
    return listOf(GRAPHQL_JSON, LEGACY_JSON)
        .mapNotNull { offer ->
            val match = ranges.filter { it.matches(offer) }
                .maxWithOrNull(compareBy(AcceptRange::specificity, AcceptRange::quality))
            match?.takeIf { it.quality > 0 }?.let { offer to it }
        }
        .maxWithOrNull(compareBy({ it.second.quality }, { it.second.specificity }))?.first
}

private data class AcceptRange(val media: String, val quality: Double, val charsetSpecified: Boolean) {
    val specificity: Int get() = 2 * when (media) {
        "*/*" -> 0
        "application/*" -> 1
        else -> 2
    } + if (charsetSpecified) 1 else 0

    fun matches(offer: String): Boolean = media == offer || media == "application/*" || media == "*/*"

    companion object {
        fun parse(header: String): AcceptRange? {
            val pieces = header.split(';')
            val media = pieces.first().trim().lowercase()
            var quality = 1.0
            var charsetSpecified = false
            var qualitySpecified = false
            for (parameter in pieces.drop(1)) {
                val name = parameter.substringBefore('=').trim().lowercase()
                val value = parameter.substringAfter('=', "").trim().removeSurrounding("\"")
                when {
                    name == "q" && !qualitySpecified -> {
                        quality = value.toDoubleOrNull()?.takeIf { it in 0.0..1.0 } ?: return null
                        qualitySpecified = true
                    }
                    qualitySpecified -> Unit
                    name == "charset" && value.equals("utf-8", ignoreCase = true) -> charsetSpecified = true
                    else -> return null
                }
            }
            return AcceptRange(media, quality, charsetSpecified)
        }
    }
}
