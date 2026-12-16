package io.vaxcer.test

import io.vaxcer.web.annotation.ApiVersion
import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.routing.ApiVersionConfig
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ControllerTestClientVersionTest {
    @Controller
    @ApiVersion("1")
    class Orders {
        @GetMapping("/orders")
        fun v1() = "v1"

        @GetMapping("/orders")
        @ApiVersion("2")
        fun v2() = "v2"
    }

    @Test
    fun `when the client has an API version setting then the request header selects the handler`() = runBlocking {
        val client = ControllerTestClient(Orders(), apiVersion = ApiVersionConfig(header = "API-Version"))

        assertEquals("v2", client.get("/orders") { header("API-Version", "2") }.body)
        assertEquals("v1", client.get("/orders") { header("API-Version", "1") }.body)
        assertEquals(400, client.get("/orders").status)
    }
}
