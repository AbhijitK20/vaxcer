package io.vaxcer.web

import io.vaxcer.runtime.BlockingDispatcher
import io.vaxcer.runtime.BlockingWorkerRejectedException
import io.vaxcer.runtime.blocking
import io.vaxcer.web.error.DefaultErrorHandler
import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.http.zipStream
import io.vaxcer.web.json.JacksonJsonCodec
import io.vaxcer.web.json.defaultJsonMapper
import io.vaxcer.web.routing.RouteAccess
import io.vaxcer.web.routing.Router
import io.vaxcer.web.routing.routes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.milliseconds

class WebHandlerTest {
    private val errors = DefaultErrorHandler(JacksonJsonCodec(defaultJsonMapper()))
    private val router = Router().routes {
        get("/hang") { awaitCancellation() }
        get("/ok") { HttpResponse.ok("ok") }
    }

    private fun request(method: HttpMethod, path: String) = object : HttpRequest {
        override val method = method
        override val path = path
        override val headers = HttpHeaders()
        override val queryParameters = emptyMap<String, List<String>>()
        override val pathVariables = emptyMap<String, String>()
        override val body = ByteArray(0)
    }

    @Test
    fun `a saturated worker returns 503 before the response and cancels a stream before its producer starts`() = runBlocking {
        BlockingDispatcher.configure(1, 0, null)
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val worker = async(BlockingDispatcher.dispatcher) {
            started.complete(Unit)
            check(release.await(10, TimeUnit.SECONDS))
        }
        try {
            started.await()
            val routes = Router().routes { get("/busy") { blocking { error("Rejected work ran") } } }
            val handler = WebHandler(routes, errors)
            assertEquals(503, handler.handle(request(HttpMethod.GET, "/busy")).status.code)
            var attempts = 0
            val custom = WebHandler(routes, { _, _ ->
                attempts++
                blocking { error("Rejected error handler ran") }
            })
            assertEquals(503, custom.handle(request(HttpMethod.GET, "/missing")).status.code)
            assertEquals(1, attempts)
            var produced = false
            assertFailsWith<BlockingWorkerRejectedException> { zipStream { produced = true }.collect() }
            assertFalse(produced)
        } finally {
            release.countDown()
            worker.await()
            BlockingDispatcher.configure(BlockingDispatcher.DEFAULT_PARALLELISM)
        }
    }

    @Test
    fun `when a handler exceeds its time limit then the response status is 503`() = runTest {
        val handler = WebHandler(router, errors, emptyList(), null, requestTimeout = 50.milliseconds)
        assertEquals(503, handler.handle(request(HttpMethod.GET, "/hang")).status.code)
        assertEquals(200, handler.handle(request(HttpMethod.GET, "/ok")).status.code)
    }

    @Test
    fun `when a route is missing then only GET and HEAD may use the fallback handler`() = runTest {
        val handler = WebHandler(router, errors, emptyList(), null, notFound = { if (it.path == "/file") HttpResponse.ok("file") else null })
        assertEquals("file", String(handler.handle(request(HttpMethod.GET, "/file")).body))
        assertEquals(200, handler.handle(request(HttpMethod.HEAD, "/file")).status.code)
        assertEquals(404, handler.handle(request(HttpMethod.GET, "/other")).status.code)
        assertEquals(404, handler.handle(request(HttpMethod.POST, "/file")).status.code)
        assertEquals(405, handler.handle(request(HttpMethod.POST, "/ok")).status.code)
    }

    @Test
    fun `when route access is denied then the route is observed and its handler is skipped`() = runTest {
        var calls = 0
        val protectedRoutes = Router().routes { get("/users/{id}") { calls++; HttpResponse.ok("") } }
        val deny = RouteAccess { _, _ -> HttpResponse.status(HttpStatus.FORBIDDEN) }
        val handler = WebHandler(protectedRoutes, errors, emptyList(), deny)
        val observation = HttpExchangeObservation(HttpMethod.GET)

        val response = withContext(observation) { handler.handle(request(HttpMethod.GET, "/users/42")) }

        assertEquals(403, response.status.code)
        assertEquals("/users/{id}", observation.route)
        assertEquals(0, calls)
    }
}
