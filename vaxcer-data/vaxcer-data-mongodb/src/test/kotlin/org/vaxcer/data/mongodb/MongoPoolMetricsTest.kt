package org.vaxcer.data.mongodb

import com.mongodb.ServerAddress
import com.mongodb.connection.ClusterId
import com.mongodb.connection.ConnectionId
import com.mongodb.connection.ConnectionPoolSettings
import com.mongodb.connection.ServerId
import com.mongodb.event.ConnectionCheckOutFailedEvent
import com.mongodb.event.ConnectionCheckOutStartedEvent
import com.mongodb.event.ConnectionCheckedInEvent
import com.mongodb.event.ConnectionCheckedOutEvent
import com.mongodb.event.ConnectionClosedEvent
import com.mongodb.event.ConnectionPoolClosedEvent
import com.mongodb.event.ConnectionPoolCreatedEvent
import com.mongodb.event.ConnectionReadyEvent
import io.prometheus.metrics.core.metrics.Gauge
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.metrics.model.snapshots.GaugeSnapshot
import io.prometheus.metrics.model.snapshots.HistogramSnapshot
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MongoPoolMetricsTest {
    private val registry = PrometheusRegistry()
    private val metrics = MongoPoolMetrics(registry).apply { register() }
    private val cluster = ClusterId()
    private val primary = ServerId(cluster, ServerAddress("primary"))
    private val secondary = ServerId(cluster, ServerAddress("secondary"))

    @Test
    fun `closing a metrics owner releases all names for the next client`() {
        val shared = PrometheusRegistry()
        repeat(2) {
            MongoMetrics(shared).use { owner -> requireNotNull(owner.listener).register() }
            assertEquals(0, shared.scrape().count())
        }
    }

    @Test
    fun `a registration conflict rolls back only the current client's collectors`() {
        val shared = PrometheusRegistry()
        val existing = Gauge.builder().name("vaxcer_mongodb_pool_idle").help("Owned by the application.").register(shared)
        val listener = MongoPoolMetrics(shared)
        assertFailsWith<IllegalArgumentException> { listener.register() }
        assertEquals("vaxcer_mongodb_pool_idle", shared.scrape().single().metadata.name)
        shared.unregister(existing)
        listener.register()
        listener.unregister()
        assertEquals(0, shared.scrape().count())
    }

    @Test
    fun `gauges aggregate live pools across driver events`() {
        metrics.connectionPoolCreated(ConnectionPoolCreatedEvent(primary, ConnectionPoolSettings.builder().maxSize(8).build()))
        metrics.connectionPoolCreated(ConnectionPoolCreatedEvent(secondary, ConnectionPoolSettings.builder().maxSize(12).build()))
        val connection = ConnectionId(primary)
        val identifiedConnection = ConnectionId(primary, connection.localValue, 123L)
        metrics.connectionReady(ConnectionReadyEvent(connection, 0))
        metrics.connectionReady(ConnectionReadyEvent(ConnectionId(secondary), 0))
        metrics.connectionCheckOutStarted(ConnectionCheckOutStartedEvent(primary, 1))
        metrics.connectionCheckOutStarted(ConnectionCheckOutStartedEvent(secondary, 2))
        metrics.connectionCheckedOut(ConnectionCheckedOutEvent(identifiedConnection, 1, 100_000_000))

        assertEquals(mapOf("max" to 20.0, "idle" to 1.0, "pending" to 1.0, "acquired" to 1.0), gauges())

        metrics.connectionCheckOutFailed(ConnectionCheckOutFailedEvent(secondary, 2, ConnectionCheckOutFailedEvent.Reason.TIMEOUT, 200_000_000))
        metrics.connectionCheckedIn(ConnectionCheckedInEvent(identifiedConnection, 1))
        metrics.connectionClosed(ConnectionClosedEvent(identifiedConnection, ConnectionClosedEvent.Reason.IDLE))
        metrics.connectionPoolClosed(ConnectionPoolClosedEvent(secondary))

        assertEquals(mapOf("max" to 8.0, "idle" to 0.0, "pending" to 0.0, "acquired" to 0.0), gauges())
        val acquisitions = registry.scrape().filterIsInstance<HistogramSnapshot>().single().dataPoints
        val durations = acquisitions.associate { requireNotNull(it.labels.get("outcome")) to it.sum }
        assertEquals(mapOf("success" to 0.1, "timeout" to 0.2), durations)
    }

    private fun gauges(): Map<String, Double> = registry.scrape().filterIsInstance<GaugeSnapshot>().associate {
        it.metadata.name.removePrefix("vaxcer_mongodb_pool_") to it.dataPoints.single().value
    }
}
