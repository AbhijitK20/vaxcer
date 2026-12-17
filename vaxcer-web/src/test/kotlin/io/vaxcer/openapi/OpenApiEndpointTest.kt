package io.vaxcer.openapi

import io.vaxcer.core.env.Environment
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.routing.Router
import io.vaxcer.web.routing.routes
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class OpenApiEndpointTest {
    @Test
    fun `document exclusions combine configured route patterns with enabled documentation paths`() {
        val properties = OpenApiProperties(path = "/spec", uiPath = "/docs")
        assertEquals(setOf("/spec"), properties.excludedPaths(Environment.empty()))
        assertEquals(setOf("/spec"), properties.excludedPaths(Environment.of("vaxcer.openapi.exclude-paths" to "")))

        val environment = Environment.of(
            "vaxcer.openapi.exclude-paths[0]" to "/health",
            "vaxcer.openapi.exclude-paths[1]" to "/orders/{id}",
        )
        assertEquals(setOf("/spec", "/docs", "/health", "/orders/{id}"), properties.copy(ui = true).excludedPaths(environment))
    }

    @Test
    fun `startup prepares the document once with routes contributed after the endpoint`() {
        val snapshots = mutableListOf<List<String>>()
        val endpoint = OpenApiEndpoint(OpenApiProperties()) { routes ->
            snapshots += routes.map { it.pattern.raw }
            byteArrayOf()
        }
        val router = Router()
        router.routes(endpoint::register)
        router.routes { get("/last") { HttpResponse.ok("Ready") } }

        endpoint.afterRoutesRegistered()
        endpoint.afterRoutesRegistered()

        assertEquals(listOf(listOf("/openapi.json", "/last")), snapshots)
    }
}
