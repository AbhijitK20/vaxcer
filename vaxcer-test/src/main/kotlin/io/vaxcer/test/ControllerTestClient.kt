package io.vaxcer.test

import io.netty.handler.codec.http.QueryStringDecoder
import io.vaxcer.runtime.RequestContext
import io.vaxcer.web.WebHandler
import io.vaxcer.web.error.DefaultErrorHandler
import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.http.RequestBodyStream
import io.vaxcer.web.http.RequestIds
import io.vaxcer.web.json.JacksonJsonCodec
import io.vaxcer.web.json.defaultJsonMapper
import io.vaxcer.web.mvc.ControllerRegistrar
import io.vaxcer.web.mvc.validateParametersWith
import io.vaxcer.web.routing.Router
import jakarta.validation.Validator
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tools.jackson.databind.json.JsonMapper
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.toKotlinDuration

/**
 * Calls the supplied controllers without scanning packages, starting workers or binding a socket.
 * Pass test doubles to their constructors. Only the supplied controllers participate in routing.
 */
public class ControllerTestClient private constructor(
    controllers: Array<out Any>,
    private val mapper: JsonMapper,
    configure: ControllerRegistrar.() -> Unit,
) {
    public constructor(vararg controllers: Any, mapper: JsonMapper = defaultJsonMapper()) : this(controllers, mapper, configure = {})

    /** Enables Jakarta Validation before registering the controllers. The caller owns the validator. */
    public constructor(vararg controllers: Any, mapper: JsonMapper = defaultJsonMapper(), validator: Validator) :
        this(controllers, mapper, configure = { validateParametersWith(validator) })

    private val handler: WebHandler
    private val requestIds = RequestIds()

    init {
        require(controllers.isNotEmpty()) { "Supply at least one controller" }
        val router = Router()
        val codec = JacksonJsonCodec(mapper)
        val registrar = ControllerRegistrar(router, codec).apply(configure)
        controllers.forEach(registrar::register)
        handler = WebHandler(router, DefaultErrorHandler(codec))
    }

    public suspend fun get(path: String, configure: TestRequest.() -> Unit = {}): TestResponse =
        request(HttpMethod.GET, path, configure = configure)

    public suspend fun post(path: String, body: Any? = null, configure: TestRequest.() -> Unit = {}): TestResponse =
        request(HttpMethod.POST, path, body, configure)

    /** Returns a buffered response for assertions. Use [exchange] for streaming handlers. */
    public suspend fun request(
        method: HttpMethod,
        path: String,
        body: Any? = null,
        configure: TestRequest.() -> Unit = {},
    ): TestResponse {
        val response = exchange(method, path, body, configure)
        check(response.stream == null) { "Streaming response from $method $path. Use exchange() to collect it" }
        val headers = response.headers.names.associateWith { response.headers.getAll(it) }
        return TestResponse("$method $path", response.status.code, headers, response.body, mapper)
    }

    /**
     * Returns the response before collecting its stream. [TestRequest.timeout] covers handler execution.
     * Collect [HttpResponse.stream] in the test to control cancellation and the number of chunks read.
     */
    public suspend fun exchange(
        method: HttpMethod,
        path: String,
        body: Any? = null,
        configure: TestRequest.() -> Unit = {},
    ): HttpResponse {
        val input = testRequest(mapper, body, configure)
        val request = try {
            input.toRequest(method, path, handler::acceptsStreamingBody)
        } catch (_: IllegalArgumentException) {
            return HttpResponse.text("Invalid percent encoding in the query string", HttpStatus.BAD_REQUEST).forMethod(method)
        }
        val context = RequestContext(requestIds.select(request.headers))
        val response = withTimeout(input.timeout.toKotlinDuration()) {
            withContext(context) { handler.handle(request) }
        }
        check(response.webSocket == null) { "Use TestClient.webSocket() for a WebSocket upgrade" }
        requestIds.setIfAbsent(response.headers, context.requestId)
        val stream = response.stream
        if (stream == null || method == HttpMethod.HEAD) return response.forMethod(method)
        return HttpResponse(response.status, response.headers, stream = stream.flowOn(context))
    }
}

private fun HttpResponse.forMethod(method: HttpMethod): HttpResponse {
    if (method != HttpMethod.HEAD) return this
    val length = contentLength(head = true)
    val fields = headers.copy()
    if (length == null) fields.remove(HttpHeaders.CONTENT_LENGTH) else fields[HttpHeaders.CONTENT_LENGTH] = length
    return HttpResponse(status, fields)
}

internal fun TestRequest.toRequest(
    method: HttpMethod,
    path: String,
    acceptsStreamingBody: (HttpMethod, String) -> Boolean = { _, _ -> false },
): HttpRequest {
    val query = queryString()
    val uri = if ('?' in path && query.isNotEmpty()) path + "&" + query.drop(1) else path + query
    val decoder = QueryStringDecoder(uri)
    val rawPath = decoder.rawPath()
    val streaming = acceptsStreamingBody(method, rawPath)
    val bytes = bodyBytes()
    return object : HttpRequest {
        override val method = method
        override val path = rawPath
        override val queryParameters = decoder.parameters()
        override val headers = HttpHeaders().also { target ->
            this@toRequest.headers.forEach { (name, value) -> target.add(name, value) }
            if (bytes != null && HttpHeaders.CONTENT_LENGTH !in target && "Transfer-Encoding" !in target) {
                target[HttpHeaders.CONTENT_LENGTH] = bytes.size.toString()
            }
        }
        override val pathVariables = emptyMap<String, String>()
        override val body = if (streaming || bytes == null) byteArrayOf() else bytes
        override val bodyStream = if (streaming) {
            TestBodyStream(bytes, headers[HttpHeaders.CONTENT_LENGTH]?.toLongOrNull()?.takeIf { it >= 0 })
        } else null
    }
}

private class TestBodyStream(
    private val bytes: ByteArray?,
    override val contentLength: Long?,
) : RequestBodyStream {
    private val collected = AtomicBoolean()

    override suspend fun collect(collector: FlowCollector<ByteArray>) {
        check(collected.compareAndSet(false, true)) { "The request body stream can be collected only once" }
        if (bytes != null && bytes.isNotEmpty()) collector.emit(bytes)
    }
}
