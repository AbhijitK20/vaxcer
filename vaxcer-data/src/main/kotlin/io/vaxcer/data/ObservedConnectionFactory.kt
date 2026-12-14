package io.vaxcer.data

import io.r2dbc.pool.ConnectionPool
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.R2dbcTimeoutException
import io.r2dbc.spi.Wrapped
import io.vaxcer.core.ConnectionPoolObserver
import io.vaxcer.core.ConnectionPoolObserver.Outcome
import org.slf4j.LoggerFactory
import reactor.core.publisher.Mono
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

internal class ObservedConnectionFactory(
    private val pool: ConnectionPool,
    private val observer: ConnectionPoolObserver,
) : ConnectionFactory by pool, Wrapped<ConnectionFactory> {
    init {
        pool.metrics.ifPresent { metrics ->
            notifyObserver {
                observer.observe(object : ConnectionPoolObserver.Pool {
                    override val acquired: Int get() = metrics.acquiredSize()
                    override val idle: Int get() = metrics.idleSize()
                    override val maxSize: Int get() = metrics.maxAllocatedSize
                    override val pending: Int get() = metrics.pendingAcquireSize()
                })
            }
        }
    }

    override fun unwrap(): ConnectionFactory = pool

    override fun create(): Mono<Connection> = Mono.defer {
        val started = System.nanoTime()
        val recorded = AtomicBoolean()

        // Cancellation can race with a pool signal or arrive from the subscriber during handoff.
        fun finish(outcome: Outcome) {
            if (recorded.compareAndSet(false, true)) {
                notifyObserver { observer.acquisition(outcome, System.nanoTime() - started) }
            }
        }

        pool.create()
            .doOnSuccess { finish(if (it != null) Outcome.SUCCESS else Outcome.ERROR) }
            .doOnError { error ->
                finish(when (error) {
                    is R2dbcTimeoutException, is TimeoutException -> Outcome.TIMEOUT
                    is CancellationException -> Outcome.CANCELLED
                    else -> Outcome.ERROR
                })
            }
            .doOnCancel { finish(Outcome.CANCELLED) }
    }

    private inline fun notifyObserver(update: () -> Unit) {
        try {
            update()
        } catch (e: Exception) {
            LoggerFactory.getLogger(ObservedConnectionFactory::class.java).warn("Connection pool observer failed", e)
        }
    }
}
