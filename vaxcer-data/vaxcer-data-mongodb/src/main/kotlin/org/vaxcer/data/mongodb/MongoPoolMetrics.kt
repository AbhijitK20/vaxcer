package org.vaxcer.data.mongodb

import com.mongodb.connection.ServerId
import com.mongodb.event.ConnectionCheckOutFailedEvent
import com.mongodb.event.ConnectionCheckOutStartedEvent
import com.mongodb.event.ConnectionCheckedInEvent
import com.mongodb.event.ConnectionCheckedOutEvent
import com.mongodb.event.ConnectionClosedEvent
import com.mongodb.event.ConnectionPoolClosedEvent
import com.mongodb.event.ConnectionPoolCreatedEvent
import com.mongodb.event.ConnectionPoolListener
import com.mongodb.event.ConnectionReadyEvent
import io.prometheus.metrics.core.metrics.GaugeWithCallback
import io.prometheus.metrics.core.metrics.Histogram
import io.prometheus.metrics.model.registry.Collector
import io.prometheus.metrics.model.registry.PrometheusRegistry
import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelResolver
import java.util.concurrent.TimeUnit.NANOSECONDS

// The container closes dependencies after their clients, even when another Vaxel fails to start.
internal class MongoMetrics(registry: PrometheusRegistry?) : AutoCloseable {
    val listener = registry?.let(::MongoPoolMetrics)

    companion object {
        fun create(resolver: VaxelResolver): MongoMetrics =
            MongoMetrics(resolver.resolve(InjectionPoint(PrometheusRegistry::class, optional = true)))
    }

    override fun close() {
        listener?.unregister()
    }
}

/** Aggregates the driver's per-server pool events without adding server address labels. */
internal class MongoPoolMetrics(private val registry: PrometheusRegistry) : ConnectionPoolListener {
    private class Pool(val maxSize: Int) {
        val ready = mutableSetOf<Long>()
        val acquired = mutableSetOf<Long>()
        var pending = 0
    }

    private val pools = mutableMapOf<ServerId, Pool>()
    private val registered = mutableListOf<Collector>()
    private val acquisitionTime = Histogram.builder()
        .name("vaxcer_mongodb_pool_acquire_seconds")
        .help("Time from requesting a MongoDB connection until checkout succeeds or fails.")
        .labelNames("outcome").build()

    fun register() {
        fun gauge(suffix: String, help: String, read: () -> Long) {
            registered += GaugeWithCallback.builder().name("vaxcer_mongodb_pool_$suffix").help(help)
                .callback { it.call(read().toDouble()) }.register(registry)
        }
        try {
            gauge("acquired", "MongoDB connections currently checked out.") { total { it.acquired.size } }
            gauge("idle", "Established MongoDB connections not checked out.") { total { it.ready.size - it.acquired.size } }
            gauge("max", "Combined MongoDB pool capacity. Zero indicates an unlimited pool or no pools.", ::capacity)
            gauge("pending", "MongoDB connection checkout attempts in progress.") { total { it.pending } }
            registry.register(acquisitionTime)
            registered += acquisitionTime
        } catch (failure: Throwable) {
            unregister()
            throw failure
        }
    }

    fun unregister() {
        registered.forEach(registry::unregister)
        registered.clear()
    }

    override fun connectionPoolCreated(event: ConnectionPoolCreatedEvent) {
        synchronized(pools) { pools[event.serverId] = Pool(event.settings.maxSize) }
    }

    override fun connectionPoolClosed(event: ConnectionPoolClosedEvent) {
        synchronized(pools) { pools.remove(event.serverId) }
    }

    override fun connectionReady(event: ConnectionReadyEvent) = update(event.connectionId.serverId) {
        ready.add(event.connectionId.localValue)
    }

    override fun connectionClosed(event: ConnectionClosedEvent) = update(event.connectionId.serverId) {
        ready.remove(event.connectionId.localValue)
        acquired.remove(event.connectionId.localValue)
    }

    override fun connectionCheckOutStarted(event: ConnectionCheckOutStartedEvent) = update(event.serverId) { pending++ }

    override fun connectionCheckedOut(event: ConnectionCheckedOutEvent) {
        update(event.connectionId.serverId) {
            pending = (pending - 1).coerceAtLeast(0)
            acquired.add(event.connectionId.localValue)
        }
        acquisitionTime.labelValues("success").observe(event.getElapsedTime(NANOSECONDS) / 1e9)
    }

    override fun connectionCheckOutFailed(event: ConnectionCheckOutFailedEvent) {
        update(event.serverId) { pending = (pending - 1).coerceAtLeast(0) }
        val outcome = if (event.reason == ConnectionCheckOutFailedEvent.Reason.TIMEOUT) "timeout" else "error"
        acquisitionTime.labelValues(outcome).observe(event.getElapsedTime(NANOSECONDS) / 1e9)
    }

    override fun connectionCheckedIn(event: ConnectionCheckedInEvent) = update(event.connectionId.serverId) {
        acquired.remove(event.connectionId.localValue)
    }

    private inline fun update(server: ServerId, action: Pool.() -> Unit) {
        synchronized(pools) { pools[server]?.action() }
    }

    private inline fun total(value: (Pool) -> Int): Long = synchronized(pools) {
        pools.values.sumOf { value(it).toLong() }
    }

    private fun capacity(): Long = synchronized(pools) {
        if (pools.values.any { it.maxSize == 0 }) 0 else pools.values.sumOf { it.maxSize.toLong() }
    }
}
