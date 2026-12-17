package org.vaxcer.web.client

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ClientInterceptorTest {
    private class Stop : RuntimeException()

    @Test
    fun `when a client is derived then interceptors retain their order and receive its request settings`() {
        val calls = mutableListOf<String>()
        val record = ClientInterceptor { request, next ->
            calls += "first ${request.url} ${request.headerValue("X-Tenant")}"
            request.header("X-Added", "yes")
            next.proceed(request)
        }
        val stop = ClientInterceptor { request, _ ->
            calls += "second ${request.headerValue("X-Added")}"
            throw Stop()
        }
        WebClient.create(interceptors = listOf(record, stop)).use { owner ->
            val client = owner.withBaseUrl("https://api.example.com").withHeader("X-Tenant", "t1")
            assertFailsWith<Stop> { runBlocking { client.get("/users/{id}", "a b").query("q", "x").exchange() } }
        }
        assertEquals(listOf("first https://api.example.com/users/a%20b?q=x t1", "second yes"), calls)
    }
}
