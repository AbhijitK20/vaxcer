package org.vaxcer.openapi

import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.routing.ApiVersionConfig
import org.vaxcer.web.routing.RouteHandler
import org.vaxcer.web.routing.Router
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class DocumentedRoutesTest {
    private val ok = RouteHandler { HttpResponse.ok("") }

    @Test
    fun `when a path has several API versions then the document keeps the default, then the unversioned, then the highest`() {
        val router = Router()
        val v1 = router.add(HttpMethod.GET, "/orders", "1.9", ok)
        val v2 = router.add(HttpMethod.GET, "/orders", "1.10", ok)
        val plain = router.add(HttpMethod.GET, "/orders", ok)
        val items = router.add(HttpMethod.GET, "/items", "2", ok)

        assertEquals(listOf(v1, items), documentedRoutes(router.routes, defaultVersion = "1.9"))
        assertEquals(listOf(plain, items), documentedRoutes(router.routes, defaultVersion = null))
        assertEquals(listOf(v2), documentedRoutes(listOf(v1, v2), defaultVersion = null))
    }

    @Test
    fun `when a versioned route needs the version header then the operation documents it`() {
        val router = Router()
        router.add(HttpMethod.GET, "/orders", "1", ok)
        router.add(HttpMethod.GET, "/items", "2", ok)
        val generator = OpenApiGenerator("3.1.0").apply { apiVersion = ApiVersionConfig(header = "API-Version", defaultVersion = "2") }

        @Suppress("UNCHECKED_CAST")
        val paths = generator.generate(router.routes)["paths"] as Map<String, Map<String, Map<String, Any?>>>
        val orders = paths.getValue("/orders").getValue("get")["parameters"]
        val items = paths.getValue("/items").getValue("get")["parameters"]
        assertEquals(listOf(mapOf("name" to "API-Version", "in" to "header", "required" to true, "schema" to mapOf("type" to "string", "enum" to listOf("1")))), orders)
        assertEquals(false, (items as List<Map<String, Any?>>).single()["required"])
    }
}
