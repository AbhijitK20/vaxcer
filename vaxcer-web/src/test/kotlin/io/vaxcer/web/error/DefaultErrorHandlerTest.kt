package io.vaxcer.web.error

import io.mockk.every
import io.mockk.mockk
import io.vaxcer.cache.CacheLoadRejectedException
import io.vaxcer.cache.LocalCache
import io.vaxcer.web.http.HttpHeaders
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.http.HttpRequest
import io.vaxcer.web.http.HttpStatus
import io.vaxcer.web.json.JacksonJsonCodec
import io.vaxcer.web.json.JsonCodec
import io.vaxcer.web.json.defaultJsonMapper
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.concurrent.RejectedExecutionException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.minutes

class DefaultErrorHandlerTest {
    private val mapper = defaultJsonMapper()
    private val handler = DefaultErrorHandler(JacksonJsonCodec(mapper))
    private val request = mockk<HttpRequest> {
        every { method } returns HttpMethod.GET
        every { path } returns "/products"
    }

    @Test
    fun `when the cache rejects a load then the response is 503 without the load limit`() = runTest {
        val cache = LocalCache<String, String>(maxEntries = 2, ttl = 1.minutes, maxConcurrentLoads = 1)
        val rejection = assertFailsWith<CacheLoadRejectedException> {
            cache.getOrLoad("first") { cache.getOrLoad("second") { error("Unexpected load") } }
        }

        val response = handler.handle(request, rejection)

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.status)
        assertEquals(JsonCodec.CONTENT_TYPE, response.headers[HttpHeaders.CONTENT_TYPE])
        assertEquals(mapper.readTree("""{"status":503,"error":"Service Unavailable","path":"/products"}"""), mapper.readTree(response.body))
    }

    @Test
    fun `when another executor rejects a task then the response is 500`() = runTest {
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, handler.handle(request, RejectedExecutionException()).status)
    }
}
