package org.vaxcer.devtools

import org.vaxcer.core.ConditionalOnProperty
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.health.HealthIndicator
import org.vaxcer.core.health.HealthStatus
import org.vaxcer.shell.Argument
import org.vaxcer.shell.Command
import org.vaxcer.shell.ShellComponent
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.routing.Route
import org.vaxcer.web.routing.RouteMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@ShellComponent
@ConditionalOnProperty("vaxcer.devtools.enabled", havingValue = "true")
internal class DevToolsCommands(private val container: VaxelContainer, private val startup: Startup) {
    private val environment = container.environment

    @Command("routes", "List registered HTTP routes")
    fun routes(): String = startup.routes?.joinToString("\n") { it.describe() } ?: NO_ROUTES

    @Command("routes match", "Resolve an HTTP method and path without invoking the handler")
    fun match(@Argument method: HttpMethod, @Argument path: String): String {
        val match = startup.match ?: return NO_ROUTES
        require(path.startsWith("/")) { "Expected an absolute path" }
        return when (val result = match(method, path.substringBefore('?'))) {
            is RouteMatch.Found -> result.route.describe() + " " + result.pathVariables
            is RouteMatch.MethodNotAllowed -> "Method not allowed. Allowed: " + result.allowed.joinToString()
            RouteMatch.NotFound -> "No matching route"
            // This command sends no API version. Handlers without @ApiVersion would have matched.
            is RouteMatch.UnsupportedVersion -> "Requires an API version. Supported: " + result.supported.sorted().joinToString()
        }
    }

    @Command("vaxels", "List registered Vaxels and their declared types")
    fun vaxels(): String = container.vaxelDefinitions.joinToString("\n") { "${it.name}  ${it.type.java.name}" }

    @Command("vaxels tree", "Show dependencies selected during construction")
    fun tree(@Argument name: String): String {
        require(name in container.vaxelNames) { "Unknown Vaxel '$name'" }
        return startup.tree(name)
    }

    @Command("config explain", "Show configuration sources in priority order, without values")
    fun explain(@Argument key: String): String {
        val sources = environment.sourcesOf(key) ?: return "Configuration origins unavailable"
        val builder = startup.builderKeys.any { environment.matchesKey(key, it) }
        val names = if (builder) listOf("VaxcerBuilder") + sources else sources
        if (names.isEmpty()) return "No explicit source for this key"
        // Do not resolve placeholders or print raw values. Even innocuous keys can refer to secrets.
        return names.mapIndexed { index, name ->
            when {
                !builder && !environment.containsKey(key) -> "Replaced by a higher-priority property: $name"
                index == 0 -> "Effective: $name"
                else -> "Overridden by a higher-priority source: $name"
            }
        }.joinToString("\n")
    }

    @Command("profiles", "Show active profiles")
    fun profiles(): String = environment.activeProfiles.joinToString().ifEmpty { "No active profiles" }

    @Command("modules", "Show loaded modules and missing activation keys")
    fun modules(): String = startup.modules?.joinToString { module ->
        container.missingModuleProperty(module)?.let { "$module (defaults skipped, missing '$it')" } ?: module
    } ?: "Module information unavailable"

    @Command("ksp report", "Show generated and reflective Vaxels and HTTP handler counts")
    fun report(): String {
        val scanned = container.vaxelDefinitions.mapNotNull { definition ->
            startup.definitions[definition]?.let { generated ->
                definition.name + if (generated) "  generated" else "  reflection"
            }
        }
        return listOf(
            "Vaxel discovery: ${container.definitionMode ?: "unavailable"}",
            "HTTP handlers: ${startup.handlerReport ?: "unavailable"}",
        ).plus(scanned).joinToString("\n")
    }

    @Command("health", "Run the registered health indicators")
    suspend fun health(): String = healthResults().ifEmpty { listOf("No health indicators registered") }.joinToString("\n")

    @Command("doctor", "Run application and module checks")
    suspend fun doctor(): String = buildList {
        add("[PASS] Container initialized (${container.vaxelNames.size} Vaxels)")
        add(startup.routes?.let { "[PASS] HTTP routes registered (${it.size})" } ?: "[SKIP] $NO_ROUTES")
        addAll(healthResults())
        for (check in container.getAll<DiagnosticCheck>()) add(result(check.name) { check.check() })
    }.joinToString("\n")

    private suspend fun healthResults(): List<String> = container.getAll<HealthIndicator>().map { indicator ->
        result(indicator.name) {
            if (indicator.check().status == HealthStatus.UP) DiagnosticStatus.PASS else DiagnosticStatus.FAIL
        }
    }

    private suspend fun result(name: String, check: suspend () -> DiagnosticStatus): String {
        val timeout = environment.property<Duration>("vaxcer.health.timeout") ?: 5.seconds
        val status = try {
            withTimeout(timeout) { check() }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            return "[FAIL] $name (timed out)"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Third-party exceptions can include credentials and connection strings.
            return "[FAIL] $name (${e.javaClass.simpleName})"
        }
        return "[$status] $name"
    }

    private fun Route.describe(): String {
        val info = handler.handlerInfo ?: return toString()
        return "$this  ${info.controllerType.simpleName}.${info.function.name}"
    }

    private companion object {
        const val NO_ROUTES = "HTTP routes unavailable in this context"
    }
}
