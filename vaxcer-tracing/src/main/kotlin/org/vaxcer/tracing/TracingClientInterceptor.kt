package org.vaxcer.tracing

import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.SpanKind
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.context.propagation.TextMapSetter
import io.opentelemetry.extension.kotlin.getOpenTelemetryContext
import org.vaxcer.web.client.ClientExchange
import org.vaxcer.web.client.ClientInterceptor
import org.vaxcer.web.client.ClientRequest
import org.vaxcer.web.client.ClientResponse
import kotlinx.coroutines.currentCoroutineContext
import java.net.URI

/**
 * Starts a CLIENT span for each [org.vaxcer.web.client.WebClient] request and sends the trace context in request headers.
 * The `url.full` attribute omits the query string, which can contain secrets. Responses with status 400 or higher mark the span as an error.
 */
public class TracingClientInterceptor(openTelemetry: OpenTelemetry) : ClientInterceptor {
    private val tracer = openTelemetry.getTracer(TracingFilter.INSTRUMENTATION)
    private val propagator = openTelemetry.propagators.textMapPropagator

    override suspend fun intercept(request: ClientRequest, next: ClientExchange): ClientResponse {
        val parent = currentCoroutineContext().getOpenTelemetryContext()
        val url = request.url
        val builder = tracer.spanBuilder(request.method.name)
            .setParent(parent)
            .setSpanKind(SpanKind.CLIENT)
            .setAttribute("http.request.method", request.method.name)
            .setAttribute("url.full", URI(url.scheme, url.rawAuthority, url.rawPath, null, null).toString())
        url.host?.let { builder.setAttribute("server.address", it) }
        if (url.port > 0) builder.setAttribute("server.port", url.port.toLong())
        val span = builder.startSpan()
        try {
            propagator.inject(parent.with(span), request, RequestSetter)
            val response = next.proceed(request)
            span.setAttribute("http.response.status_code", response.status.code.toLong())
            if (response.status.code >= 400) span.setStatus(StatusCode.ERROR)
            return response
        } catch (e: Throwable) {
            span.recordExceptionType(e)
            span.setStatus(StatusCode.ERROR)
            throw e
        } finally {
            span.end()
        }
    }

    private object RequestSetter : TextMapSetter<ClientRequest> {
        override fun set(carrier: ClientRequest?, key: String, value: String) {
            carrier?.header(key, value)
        }
    }
}
