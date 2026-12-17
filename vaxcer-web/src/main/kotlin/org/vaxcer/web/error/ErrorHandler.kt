package org.vaxcer.web.error

import org.vaxcer.runtime.BlockingWorkerRejectedException
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.routing.InvalidPathException
import org.vaxcer.web.validation.ValidationException
import org.slf4j.LoggerFactory

/** Converts unhandled exceptions into responses. Register an [ErrorHandler] Vaxel to replace the default. */
public fun interface ErrorHandler {
    public suspend fun handle(request: HttpRequest, error: Throwable): HttpResponse
}

/**
 * Default error response:
 * `{"status":404,"error":"Not Found","message":"...","path":"/users/1"}`
 * Validation failures also include `"errors":[{"field":"name","message":"..."}]`.
 *
 * With [problemDetails], the response uses the RFC 9457 `application/problem+json` format:
 * `{"type":"about:blank","title":"Not Found","status":404,"detail":"...","instance":"/users/1"}`.
 * Validation failures add the same `errors` member.
 *
 * A rejected cache load returns 503 without logging a stack trace. The response omits the cause of a 5xx error.
 */
@OptIn(ExperimentalVersionOverloading::class)
public class DefaultErrorHandler(
    private val codec: JsonCodec,
    @IntroducedAt("1.5.0") private val problemDetails: Boolean = false,
) : ErrorHandler {

    override suspend fun handle(request: HttpRequest, error: Throwable): HttpResponse {
        val (status, message) = when (error) {
            is org.vaxcer.cache.CacheLoadRejectedException -> return response(request, HttpStatus.SERVICE_UNAVAILABLE, error, null)
            is ResponseStatusException -> error.status to error.reason
            is InvalidPathException -> HttpStatus.BAD_REQUEST to error.message
            else -> HttpStatus.INTERNAL_SERVER_ERROR to null
        }
        // An overloaded worker pool can reject many requests. Avoid logging a stack trace for each one.
        val rejected = status == HttpStatus.SERVICE_UNAVAILABLE && error.cause is BlockingWorkerRejectedException
        if (status.code >= 500 && !rejected) {
            log.error("Request failed: {} {}", request.method, request.path, error)
        } else {
            log.debug("Request failed ({}): {} {}: {}", status.code, request.method, request.path, error.message)
        }
        return response(request, status, error, message)
    }

    private fun response(request: HttpRequest, status: HttpStatus, error: Throwable, message: String?): HttpResponse {
        val body = LinkedHashMap<String, Any>()
        if (problemDetails) {
            body["type"] = "about:blank"
            body["title"] = status.reason
            body["status"] = status.code
            if (message != null) body["detail"] = message
            body["instance"] = request.path
        } else {
            body["status"] = status.code
            body["error"] = status.reason
            if (message != null) body["message"] = message
            body["path"] = request.path
        }
        if (error is ValidationException) {
            body["errors"] = error.errors.map { mapOf("field" to it.field, "message" to it.message) }
        }

        val headers = HttpHeaders.of(HttpHeaders.CONTENT_TYPE to if (problemDetails) PROBLEM_CONTENT_TYPE else JsonCodec.CONTENT_TYPE)
        if (error is MethodNotAllowedException) {
            headers[HttpHeaders.ALLOW] = error.allowed.sorted().joinToString(", ")
        }
        return HttpResponse(status, headers, codec.write(body))
    }

    public companion object {
        /** RFC 9457 media type for problem details. */
        public const val PROBLEM_CONTENT_TYPE: String = "application/problem+json"
        private val log = LoggerFactory.getLogger(DefaultErrorHandler::class.java)
    }
}
