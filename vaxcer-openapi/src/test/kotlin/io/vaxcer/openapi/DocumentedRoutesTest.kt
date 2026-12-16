package io.vaxcer.openapi

import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpResponse
import io.vaxcer.web.routing.RouteHandler
import io.vaxcer.web.routing.Router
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
}
