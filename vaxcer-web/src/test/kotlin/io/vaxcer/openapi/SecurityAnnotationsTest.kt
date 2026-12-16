package io.vaxcer.openapi

import io.vaxcer.security.AccessMode
import io.vaxcer.security.AccessPolicy
import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.json.JacksonJsonCodec
import io.vaxcer.web.json.defaultJsonMapper
import io.vaxcer.web.mvc.ControllerRegistrar
import io.vaxcer.web.routing.Router
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class SecurityAnnotationsTest {
    @Test
    fun `when a route has a PUBLIC access policy and no configured rule then the document marks it public`() {
        val routes = ControllerRegistrar(Router(), JacksonJsonCodec(defaultJsonMapper())).register(Catalog())

        assertEquals(setOf("GET /catalog"), publicAnnotatedRoutes(routes, configured = setOf("GET /catalog/featured")))
    }

    @Controller
    @AccessPolicy(AccessMode.PUBLIC)
    class Catalog {
        @GetMapping("/catalog")
        fun list() = "all"

        // A configured rule replaces the class annotation.
        @GetMapping("/catalog/featured")
        fun featured() = "featured"

        @PostMapping("/catalog")
        @AccessPolicy(AccessMode.AUTHENTICATED)
        fun create() = "created"
    }
}
