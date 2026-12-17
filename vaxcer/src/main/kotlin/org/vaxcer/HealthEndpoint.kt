package org.vaxcer

import org.vaxcer.core.health.Health
import org.vaxcer.core.health.HealthIndicator
import org.vaxcer.core.health.HealthStatus
import org.vaxcer.web.http.HttpHeader
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.routing.RouteContributor
import org.vaxcer.web.routing.RoutesBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/** A server can answer probes before the last worker has started. */
internal class ApplicationReadiness {
    // Stopping the server directly must not prevent the application from closing its workers and container.
    val applicationStopping = AtomicBoolean()
    val serverStopping = AtomicBoolean()
    @Volatile
    var started: Boolean = false
    val ready: Boolean get() = started && !applicationStopping.get() && !serverStopping.get()
}

internal class HealthEndpoint(
    private val indicators: List<HealthIndicator>,
    settings: HealthProperties,
    private val codec: JsonCodec,
    private val readiness: ApplicationReadiness,
) : RouteContributor {
    private val timeout = settings.timeout
    private val required: List<HealthIndicator>

    init {
        val path = settings.path
        require(path.startsWith("/") && path.none { it in "{}?#" }) { "vaxcer.health.path must be a fixed path starting with /" }
        require(timeout.isPositive()) { "vaxcer.health.timeout must be positive" }
        val names = settings.readinessInclude.toSet()
        val unknown = names - indicators.map { it.name }
        require(unknown.isEmpty()) { "Unknown indicators in vaxcer.health.readiness-include: ${unknown.joinToString()}" }
        required = if (names.isEmpty()) indicators else indicators.filter { it.name in names }
    }

    /** The full health, readiness, and liveness paths, in that order. */
    val paths: List<String> = settings.path.trimEnd('/').let { base -> listOf(base.ifEmpty { "/" }, "$base/ready", "$base/live") }

    override fun register(routes: RoutesBuilder) {
        routes.get(paths[0]) { report(indicators) }
        routes.get(paths[1]) { report(required) }
        routes.get(paths[2]) { json(HttpStatus.OK, mapOf("status" to HealthStatus.UP.name)) }
    }

    private suspend fun report(selected: List<HealthIndicator>): HttpResponse {
        if (!readiness.ready) return unavailable()
        val results = coroutineScope { selected.map { indicator -> async { indicator.name to check(indicator) } }.awaitAll() }
        // Shutdown can begin while the checks are suspended.
        if (!readiness.ready) return unavailable()
        val up = results.all { it.second.status == HealthStatus.UP }
        val checks = LinkedHashMap<String, Any>()
        for ((name, health) in results) {
            checks[name] = if (health.details.isEmpty()) mapOf("status" to health.status.name)
            else mapOf("status" to health.status.name, "details" to health.details)
        }
        val status = if (up) HealthStatus.UP else HealthStatus.DOWN
        return json(if (up) HttpStatus.OK else HttpStatus.SERVICE_UNAVAILABLE, mapOf("status" to status.name, "checks" to checks))
    }

    private suspend fun check(indicator: HealthIndicator): Health = try {
        withTimeout(timeout) { indicator.check() }
    } catch (_: TimeoutCancellationException) {
        Health.down(mapOf("error" to "timed out after $timeout"))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Report the exception type only. Messages can contain hosts or credentials.
        Health.down(mapOf("error" to e.javaClass.name))
    }

    private fun json(status: HttpStatus, body: Any): HttpResponse =
        HttpResponse(
            status,
            HttpHeaders.of(HttpHeaders.CONTENT_TYPE to JsonCodec.CONTENT_TYPE, HttpHeader.CACHE_CONTROL.fieldName to "no-store"),
            codec.write(body),
        )

    private fun unavailable() = json(HttpStatus.SERVICE_UNAVAILABLE, mapOf("status" to "OUT_OF_SERVICE"))
}
