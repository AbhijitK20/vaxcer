package org.vaxcer.metrics

import io.prometheus.metrics.core.metrics.Counter
import io.prometheus.metrics.core.metrics.Gauge
import io.prometheus.metrics.core.metrics.GaugeWithCallback
import io.prometheus.metrics.core.metrics.Histogram
import io.prometheus.metrics.expositionformats.ExpositionFormats
import io.prometheus.metrics.model.registry.PrometheusRegistry
import org.vaxcer.core.ConnectionPoolObserver
import org.vaxcer.messaging.MessageObserver
import org.vaxcer.messaging.SubscriptionLagObserver
import org.vaxcer.runtime.BlockingDispatcher
import org.vaxcer.runtime.BlockingWorkerObserver
import org.vaxcer.web.HttpServerObserver
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpResponse
import org.vaxcer.web.routing.RouteContributor
import org.vaxcer.web.routing.RoutesBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.time.Duration

internal class VaxcerMetrics(
    private val registry: PrometheusRegistry,
    private val path: String,
    override val eventLoopLagInterval: Duration,
) : HttpServerObserver, BlockingWorkerObserver, ConnectionPoolObserver, MessageObserver, SubscriptionLagObserver, RouteContributor, AutoCloseable {
    init {
        require(path.startsWith("/") && path.none { it in "{}?#" }) { "vaxcer.metrics.path must be a fixed path starting with /" }
        require(eventLoopLagInterval.isFinite() && !eventLoopLagInterval.isNegative()) {
            "vaxcer.metrics.event-loop-lag-interval must be finite and nonnegative"
        }
    }

    private val formats = ExpositionFormats.init()
    private val loopLag = Histogram.builder()
        .name("vaxcer_event_loop_lag_seconds").help("Delay beyond each I/O loop's scheduled sample time.")
        .classicUpperBounds(0.0001, 0.0005, 0.001, 0.0025, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 5.0)
        .labelNames("loop").register(registry)
    private val active = Gauge.builder()
        .name("vaxcer_http_requests_active").help("Admitted HTTP requests awaiting completion.").register(registry)
    private val rejected = Counter.builder()
        .name("vaxcer_http_requests_rejected_total").help("HTTP requests rejected at the concurrency limit.").register(registry)
    private val writeTimeouts = Counter.builder()
        .name("vaxcer_http_response_write_timeouts_total").help("Response streams closed after a stalled write.").register(registry)
    private val runningWorkers = Gauge.builder()
        .name("vaxcer_blocking_running").help("Blocking tasks currently running.").register(registry)
    private val pendingWorkers = Gauge.builder()
        .name("vaxcer_blocking_pending").help("Blocking tasks waiting for a worker.").register(registry)
    private val workerWait = Histogram.builder()
        .name("vaxcer_blocking_queue_wait_seconds").help("Time spent waiting for a blocking worker.").register(registry)
    private val workerRejections = Counter.builder()
        .name("vaxcer_blocking_rejected_total").help("Blocking tasks rejected by the queue limit or timeout.")
        .labelNames("reason").register(registry)
    private val acquisitionTime = Histogram.builder()
        .name("vaxcer_db_pool_acquire_seconds").help("Time from requesting a pooled connection until handoff, failure or cancellation.")
        .labelNames("outcome").register(registry)
    private val http = Histogram.builder()
        .name("vaxcer_http_request_duration_seconds")
        .help("Time from dispatch until the final write or disconnect.")
        .labelNames("method", "route", "status", "outcome").register(registry)
    private val messages = Counter.builder()
        .name("vaxcer_message_attempts_total").help("Message handler attempts.")
        .labelNames("group", "destination", "outcome").register(registry)
    private val age = Histogram.builder()
        .name("vaxcer_message_age_seconds").help("Age of a message at successful processing.")
        .labelNames("group", "destination").register(registry)

    private val lag = Gauge.builder()
        .name("vaxcer_message_offset_lag").help("Distance from the durable next offset to the partition end.")
        .labelNames("group", "destination", "partition").register(registry)

    override fun eventLoopLag(loopIndex: Int, elapsedNanos: Long) {
        loopLag.labelValues(loopIndex.toString()).observe(elapsedNanos / 1e9)
    }

    override fun activeRequests(delta: Int) = active.inc(delta.toDouble())
    override fun requestRejected() = rejected.inc()
    override fun responseWriteTimedOut() = writeTimeouts.inc()
    override fun running(delta: Int) = runningWorkers.inc(delta.toDouble())
    override fun pending(delta: Int) = pendingWorkers.inc(delta.toDouble())
    override fun waited(elapsedNanos: Long) = workerWait.observe(elapsedNanos / 1e9)
    override fun rejected(timedOut: Boolean) = workerRejections.labelValues(if (timedOut) "timeout" else "full").inc()

    override fun close() = BlockingDispatcher.stopObserving(this)

    override fun observe(pool: ConnectionPoolObserver.Pool) {
        fun gauge(name: String, help: String, read: () -> Int) {
            GaugeWithCallback.builder().name(name).help(help)
                .callback { it.call(read().toDouble()) }.register(registry)
        }
        gauge("vaxcer_db_pool_acquired", "Connections currently in use.") { pool.acquired }
        gauge("vaxcer_db_pool_idle", "Idle connections available to borrow.") { pool.idle }
        gauge("vaxcer_db_pool_max", "Maximum number of connections in the pool.") { pool.maxSize }
        gauge("vaxcer_db_pool_pending", "Requests waiting for a pooled connection.") { pool.pending }
    }

    override fun acquisition(outcome: ConnectionPoolObserver.Outcome, elapsedNanos: Long) {
        acquisitionTime.labelValues(outcome.name.lowercase()).observe(elapsedNanos / 1e9)
    }

    override fun lag(group: String, destination: String, partition: Int, offsetDistance: Long?) {
        val key = partition.toString()
        if (offsetDistance == null) lag.remove(group, destination, key)
        else lag.labelValues(group, destination, key).set(offsetDistance.toDouble())
    }

    override fun finished(method: HttpMethod, route: String?, status: Int?, completed: Boolean, elapsedNanos: Long) {
        http.labelValues(method.name, route ?: "UNMATCHED", status?.toString() ?: "UNKNOWN",
            if (completed) "complete" else "incomplete").observe(elapsedNanos / 1e9)
    }

    override fun processed(group: String, destination: String, recordAgeMillis: Long?) {
        messages.labelValues(group, destination, "success").inc()
        if (recordAgeMillis != null) age.labelValues(group, destination).observe(recordAgeMillis / 1000.0)
    }

    override fun failed(group: String, destination: String) {
        messages.labelValues(group, destination, "failure").inc()
    }

    override fun register(routes: RoutesBuilder) {
        routes.get(path) { request ->
            // Scrapes must still report a saturated blocking queue.
            withContext(Dispatchers.IO) {
                val writer = formats.findWriter(request.headers.getAll(HttpHeaders.ACCEPT).joinToString(","))
                val bytes = ByteArrayOutputStream()
                writer.write(bytes, registry.scrape())
                HttpResponse(headers = HttpHeaders.of(HttpHeaders.CONTENT_TYPE to writer.contentType), body = bytes.toByteArray())
            }
        }
    }
}
