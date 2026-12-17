package org.vaxcer.devtools

import org.vaxcer.core.Qualifier
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.env.EnvironmentLoader
import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.routing.Router
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DevToolsCommandsTest {
    private val startup = Startup()
    private val container = VaxelContainer()
    private val commands = DevToolsCommands(container, startup)

    @Test
    fun `the module collects no data by default`() {
        val before = container.vaxelNames
        DevToolsModule().configure(container)
        assertNull(container.observer)
        assertEquals(before, container.vaxelNames)
    }

    @Test
    fun `route diagnostics distinguish missing paths and disallowed methods without calling a handler`() {
        val router = Router()
        router.add(HttpMethod.GET, "/users/{id}") { error("Must not invoke the handler") }
        router.add(HttpMethod.GET, "/users/report") { error("Must not invoke the handler") }
        startup.routesRegistered(router.routes, router::match, 0, 0)
        assertEquals("GET /users/report {}", commands.match(HttpMethod.GET, "/users/report"))
        assertContains(commands.match(HttpMethod.HEAD, "/users/42?q=1"), "id=42")
        assertContains(commands.match(HttpMethod.POST, "/users/report"), "Method not allowed")
        assertEquals("No matching route", commands.match(HttpMethod.GET, "/reports"))
    }

    @Test
    fun `configuration explanations use binding precedence and never expand values`() {
        val env = EnvironmentLoader(
            overrides = mapOf("payment.api-key" to "private", "vaxcer.server.port" to "80"),
            systemProperties = mapOf("payment.apiKey" to "hidden"),
            environmentVariables = emptyMap(),
        ).load(emptySet()) { true }
        val command = DevToolsCommands(VaxelContainer(env), startup)
        startup.configured(emptyList(), setOf("vaxcer.server.port"))
        assertEquals(
            "Effective: overrides\nOverridden by a higher-priority source: system properties",
            command.explain("payment.apiKey"),
        )
        assertContains(command.explain("vaxcer.server.port"), "Effective: VaxcerBuilder")
    }

    class Consumer(@Qualifier("selected") val dependency: String)

    @Test
    fun `module diagnostics show only missing keys when tracing is enabled`() {
        val env = EnvironmentLoader(
            overrides = mapOf("cache.url" to "secret"),
            systemProperties = emptyMap(),
            environmentVariables = emptyMap(),
        ).load(emptySet()) { true }
        val traced = VaxelContainer(env)
        startup.configured(listOf("data", "cache"), emptySet())
        assertFalse(traced.hasModuleProperty("data", "vaxcer.data.datasource.url"))
        assertTrue(traced.hasModuleProperty("cache", "cache.url"))
        assertEquals(
            "data (defaults skipped, missing 'vaxcer.data.datasource.url'), cache",
            DevToolsCommands(traced, startup).modules(),
        )
        assertFalse(container.hasModuleProperty("data", "vaxcer.data.datasource.url"))
        assertNull(container.missingModuleProperty("data"))
    }

    @Test
    fun `dependency records include only the selected implementation`() {
        container.use {
            it.observer = startup
            it.registerInstance("selected", "first")
            it.registerInstance("other", "second")
            it.registerClass(Consumer::class)
            it.refresh()
            assertEquals("consumer\n  selected", commands.tree("consumer"))
        }
    }

    @Test
    fun `list keys report the winning source once per layer`() {
        val env = EnvironmentLoader(
            overrides = mapOf("app.hosts[0]" to "a", "app.hosts[1]" to "b"),
            systemProperties = mapOf("app.hosts" to "c"),
            environmentVariables = emptyMap(),
        ).load(emptySet()) { true }
        assertEquals(listOf("overrides", "system properties"), env.sourcesOf("app.hosts"))
    }

    @Test
    fun `shared dependencies appear once below each parent without recursively expanding them again`() {
        startup.dependency("a", "b")
        startup.dependency("a", "c")
        startup.dependency("b", "c")
        startup.dependency("c", "d")
        assertEquals("a\n  b\n    c\n      d\n  c (already shown)", startup.tree("a"))
    }

    @Test
    fun `a health indicator timeout fails only that check`() = runTest {
        container.use {
            it.registerInstance("db", object : HealthIndicator {
                override val name = "database"
                override suspend fun check(): Health = withTimeout(10) { awaitCancellation() }
            })
            it.registerInstance("cache", object : HealthIndicator {
                override val name = "cache"
                override suspend fun check(): Health = Health.up()
            })
            it.refresh()
            assertEquals("[FAIL] database (timed out)\n[PASS] cache", commands.health())
        }
    }

    @Test
    fun `a failed health check does not expose credentials or suppress other checks`() = runTest {
        container.use {
            it.registerInstance("db", object : HealthIndicator {
                override val name = "database"
                override suspend fun check(): Health = error("private credentials")
            })
            it.registerInstance("extra", object : DiagnosticCheck {
                override val name = "custom"
                override suspend fun check() = DiagnosticStatus.WARN
            })
            it.refresh()
            val report = commands.doctor()
            assertContains(report, "[FAIL] database")
            assertContains(report, "[WARN] custom")
            assertFalse("private" in report)
        }
    }
}
