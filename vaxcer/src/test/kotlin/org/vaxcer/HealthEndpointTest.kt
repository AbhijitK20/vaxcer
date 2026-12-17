package org.vaxcer

import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.routing.Router
import org.vaxcer.web.routing.routes
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.milliseconds

class HealthEndpointTest {
    private fun indicator(name: String, check: suspend () -> Health) = object : HealthIndicator {
        override val name = name
        override suspend fun check() = check()
    }

    private val readiness = ApplicationReadiness().apply { started = true }

    private suspend fun call(
        path: String,
        vararg indicators: HealthIndicator,
        include: List<String> = emptyList(),
    ): Pair<Int, Map<*, *>> {
        val payload = slot<Map<*, *>>()
        val codec = mockk<JsonCodec> { every { write(capture(payload)) } returns byteArrayOf() }
        val settings = HealthProperties(timeout = 50.milliseconds, readinessInclude = include)
        val endpoint = HealthEndpoint(indicators.toList(), settings, codec, readiness)
        val route = Router().routes(endpoint::register).routes.single { it.pattern.raw == path }
        return route.handler.handle(mockk()).status.code to payload.captured
    }

    @Test
    fun `when all indicators are healthy then readiness includes their details`() = runTest {
        val (status, report) = call("/health/ready", indicator("db") { Health.up(mapOf("pool" to 3)) })

        assertEquals(200, status)
        assertEquals("UP", report["status"])
        assertEquals(mapOf("db" to mapOf("status" to "UP", "details" to mapOf("pool" to 3))), report["checks"])
    }

    @Test
    fun `when checks fail or time out then readiness reports each failure without leaking its message`() = runTest {
        val (status, report) = call("/health",
            indicator("down") { Health.down() },
            indicator("error") { error("password=secret") },
            indicator("slow") { awaitCancellation() },
        )

        assertEquals(503, status)
        assertEquals("DOWN", report["status"])
        assertEquals(mapOf(
            "down" to mapOf("status" to "DOWN"),
            "error" to mapOf("status" to "DOWN", "details" to mapOf("error" to "java.lang.IllegalStateException")),
            "slow" to mapOf("status" to "DOWN", "details" to mapOf("error" to "timed out after 50ms")),
        ), report["checks"])
    }

    @Test
    fun `when liveness is requested then it reports UP without running indicators`() = runTest {
        var checks = 0
        val (status, report) = call("/health/live", indicator("db") { checks++; Health.down() })

        assertEquals(0, checks)
        assertEquals(200, status)
        assertEquals(mapOf("status" to "UP"), report)
    }

    @Test
    fun `when workers are starting then only liveness is available`() = runTest {
        readiness.started = false
        var calls = 0
        val db = indicator("db") { calls++; Health.up() }
        val unavailable = 503 to mapOf("status" to "OUT_OF_SERVICE")
        assertEquals(unavailable, call("/health", db))
        assertEquals(unavailable, call("/health/ready", db))
        assertEquals(200, call("/health/live", db).first)
        assertEquals(0, calls)
        readiness.started = true
        assertEquals(200, call("/health/ready").first)
    }

    @Test
    fun `when only the database is required then a cache failure affects full health only`() = runTest {
        var calls = 0
        val cache = indicator("cache") { calls++; Health.down() }
        val db = indicator("db") { Health.up() }
        val include = listOf("db")
        assertEquals(200, call("/health/ready", db, cache, include = include).first)
        assertEquals(0, calls)
        assertEquals(503, call("/health", db, cache, include = include).first)
        assertEquals(1, calls)
        assertEquals(503, call("/health/ready", indicator("db") { Health.down() }, include = include).first)
        assertFailsWith<IllegalArgumentException> { call("/health/ready", db, include = listOf("dba")) }
    }

    @Test
    fun `when shutdown begins during a probe then successful checks cannot restore readiness`() = runTest {
        val db = indicator("db") { readiness.applicationStopping.set(true); Health.up() }
        assertEquals(503, call("/health/ready", db).first)
    }

    @Test
    fun `server shutdown makes a pending probe unavailable without claiming application shutdown`() = runTest {
        val db = indicator("db") { readiness.serverStopping.set(true); Health.up() }
        assertEquals(503 to mapOf("status" to "OUT_OF_SERVICE"), call("/health/ready", db))
        assertFalse(readiness.applicationStopping.get())
    }

    @Test
    fun `when stopping then readiness leaves service and liveness stays up without running checks`() = runTest {
        var checks = 0
        val db = indicator("db") { checks++; Health.up() }
        readiness.applicationStopping.set(true)
        val unavailable = 503 to mapOf("status" to "OUT_OF_SERVICE")

        assertEquals(unavailable, call("/health/ready", db))
        assertEquals(unavailable, call("/health", db))
        assertEquals(200 to mapOf("status" to "UP"), call("/health/live", db))
        assertEquals(0, checks)
    }
}
