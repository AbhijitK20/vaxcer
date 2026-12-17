package org.vaxcer.graphql

import graphql.ExecutionResult
import graphql.GraphQLError
import graphql.language.OperationDefinition.Operation
import org.vaxcer.web.error.BindingException
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.websocket.WebSocketMessage
import org.vaxcer.web.websocket.WebSocketSession
import org.vaxcer.web.websocket.isWebSocketUpgrade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.reactivestreams.Publisher

private const val PROTOCOL = "graphql-transport-ws"
private const val PROTOCOL_HEADER = "Sec-WebSocket-Protocol"

internal class GraphQlSocket(
    private val engine: GraphQlEngine,
    private val codec: JsonCodec,
    private val properties: GraphQlProperties,
) {
    fun upgrade(request: HttpRequest): HttpResponse? {
        if (!isWebSocketUpgrade(request)) return null
        if (request.headers.getAll(PROTOCOL_HEADER).none { header -> header.split(',').any { it.trim() == PROTOCOL } }) {
            return HttpResponse.text("Offer the $PROTOCOL WebSocket subprotocol", HttpStatus.BAD_REQUEST)
        }
        return HttpResponse.webSocket { session -> Connection(session, request).handle() }.also {
            it.headers[PROTOCOL_HEADER] = PROTOCOL
        }
    }

    private inner class Connection(private val session: WebSocketSession, private val request: HttpRequest) {
        // Keep terminal frames ordered with respect to retiring and reusing an operation ID.
        private val outgoing = Mutex()
        private val operations = HashMap<String, Job>()

        suspend fun handle(): Unit = coroutineScope {
            try {
                val initialized = withTimeoutOrNull(properties.connectionInitTimeoutMillis) { initialize() }
                if (initialized == null) session.close(4408, "Connection initialisation timeout")
                if (initialized != true) return@coroutineScope
                for (frame in session.incoming) {
                    when (val message = decode(frame)) {
                        SocketMessage.Init -> throw ProtocolFailure(4429, "Too many initialisation requests")
                        is SocketMessage.Ping -> send("pong", payload = message.payload)
                        SocketMessage.Pong -> Unit
                        is SocketMessage.Subscribe -> subscribe(this, message)
                        is SocketMessage.Complete -> outgoing.withLock { operations.remove(message.id)?.cancel() }
                    }
                }
            } catch (failure: ProtocolFailure) {
                outgoing.withLock { session.close(failure.code, failure.message) }
            } finally {
                // The receive loop and all operation jobs share the connection lifetime.
                coroutineContext.job.children.forEach { it.cancel() }
            }
        }

        private suspend fun initialize(): Boolean {
            for (frame in session.incoming) {
                when (val message = decode(frame)) {
                    SocketMessage.Init -> {
                        send("connection_ack")
                        return true
                    }
                    is SocketMessage.Ping -> send("pong", payload = message.payload)
                    SocketMessage.Pong, is SocketMessage.Complete -> Unit
                    is SocketMessage.Subscribe -> throw ProtocolFailure(4401, "Unauthorized")
                }
            }
            return false
        }

        private suspend fun subscribe(scope: CoroutineScope, message: SocketMessage.Subscribe) {
            val id = message.id
            val job = outgoing.withLock {
                if (id in operations) throw ProtocolFailure(4409, "Subscriber already exists")
                if (operations.size >= properties.maxConcurrentOperations) {
                    send("error", id, listOf(mapOf("message" to "Too many active GraphQL operations")))
                    return
                }
                scope.launch(start = CoroutineStart.LAZY) { runOperation(id, message.request) }.also { operations[id] = it }
            }
            job.start()
        }

        private suspend fun runOperation(id: String, operation: GraphQlRequest) {
            val job = currentCoroutineContext().job
            val errors = try {
                engine.execute(request, operation, GraphQlTransport.WEBSOCKET) { result, kind ->
                    @Suppress("UNCHECKED_CAST")
                    val events = result.getData<Any>() as? Publisher<ExecutionResult>
                    when {
                        events != null -> collect(id, job, events)
                        !result.isDataPresent || kind == Operation.SUBSCRIPTION -> result.errors
                        else -> {
                            next(id, job, result)
                            null
                        }
                    }
                }
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                listOf(engine.resolverError(request, failure))
            }
            outgoing.withLock {
                if (operations[id] !== job) return
                if (errors == null) send("complete", id) else send("error", id, errors.map { it.toSpecification() })
                operations.remove(id)
            }
        }

        private suspend fun collect(id: String, job: Job, events: Publisher<ExecutionResult>): List<GraphQLError>? {
            var error: Throwable? = null
            events.asFlow().buffer(0).catch { error = it }.collect { next(id, job, it) }
            return error?.let { listOf(engine.resolverError(request, it)) }
        }

        private suspend fun next(id: String, job: Job, result: ExecutionResult) {
            outgoing.withLock {
                if (operations[id] === job) send("next", id, result.toSpecification())
            }
        }

        private suspend fun send(type: String, id: String? = null, payload: Any? = null) {
            val message = buildMap {
                put("type", type)
                if (id != null) put("id", id)
                if (payload != null) put("payload", payload)
            }
            session.send(codec.write(message).toString(Charsets.UTF_8))
        }
    }

    private fun decode(frame: WebSocketMessage): SocketMessage {
        if (frame !is WebSocketMessage.Text) invalidMessage()
        val message = try {
            codec.read(frame.text.toByteArray(Charsets.UTF_8), Any::class.java) as? Map<*, *> ?: invalidMessage()
        } catch (_: BindingException) {
            invalidMessage()
        }
        val payload = message["payload"]
        return when (message["type"]) {
            "connection_init", "ping", "pong" -> {
                if (payload != null && payload !is Map<*, *>) invalidMessage()
                when (message["type"]) {
                    "connection_init" -> SocketMessage.Init
                    "ping" -> SocketMessage.Ping(payload)
                    else -> SocketMessage.Pong
                }
            }
            "subscribe" -> {
                val id = message["id"] as? String ?: invalidMessage()
                val operation = try {
                    GraphQlRequest.from(payload)
                } catch (_: InvalidGraphQlRequest) {
                    invalidMessage()
                }
                SocketMessage.Subscribe(id, operation)
            }
            "complete" -> SocketMessage.Complete(message["id"] as? String ?: invalidMessage())
            else -> invalidMessage()
        }
    }

    private fun invalidMessage(): Nothing = throw ProtocolFailure(4400, "Invalid GraphQL WebSocket message")

    private class ProtocolFailure(val code: Int, override val message: String) : Exception(message)

    private sealed interface SocketMessage {
        data object Init : SocketMessage
        data class Ping(val payload: Any?) : SocketMessage
        data object Pong : SocketMessage
        data class Subscribe(val id: String, val request: GraphQlRequest) : SocketMessage
        data class Complete(val id: String) : SocketMessage
    }
}
