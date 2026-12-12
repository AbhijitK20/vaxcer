package io.vaxcer.web.mvc

import io.mockk.every
import io.mockk.mockk
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PathVariable
import io.vaxcer.web.annotation.RateLimit
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.json.JacksonJsonCodec
import io.vaxcer.web.json.defaultJsonMapper
import io.vaxcer.web.routing.Router
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ControllerRegistrarTest {
    private val registrar = ControllerRegistrar(Router(), JacksonJsonCodec(defaultJsonMapper()))

    class WrongPathVariable {
        @GetMapping("/items/{id}")
        fun get(@PathVariable itemId: Long) = itemId
    }

    @Test
    fun `when a path parameter is absent from the route then registration identifies the missing variable`() {
        val error = assertFailsWith<IllegalStateException> { registrar.register(WrongPathVariable()) }
        assertContains(error.message.orEmpty(), "{itemId}")
    }

    class Unknown
    class UnbindableParameter {
        @GetMapping("/items")
        fun get(unknown: Unknown) = unknown.toString()
    }

    @Test
    fun `when no resolver can bind a parameter then registration identifies the parameter`() {
        val error = assertFailsWith<IllegalStateException> { registrar.register(UnbindableParameter()) }
        assertContains(error.message.orEmpty(), "unknown")
    }

    class LimitedController {
        @RateLimit(requests = 1)
        @GetMapping("/search")
        fun search() = HttpResponse.noContent()

        @RateLimit(requests = 1)
        @GetMapping("/export")
        fun export() = HttpResponse.noContent()
    }

    @Test
    fun `annotated methods have independent quotas for each client address`() = runTest {
        val routes = registrar.register(LimitedController()).associate { it.pattern.raw to it.handler }
        val first = mockk<HttpRequest> { every { remoteAddress } returns "192.0.2.1" }
        val second = mockk<HttpRequest> { every { remoteAddress } returns "192.0.2.2" }
        val search = routes.getValue("/search")
        assertEquals(204, search.handle(first).status.code)
        assertEquals(429, search.handle(first).status.code)
        assertEquals(204, search.handle(second).status.code)
        assertEquals(204, routes.getValue("/export").handle(first).status.code)
    }
}
