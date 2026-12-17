package org.vaxcer.data

import io.mockk.every
import io.mockk.mockk
import io.r2dbc.pool.ConnectionPool
import io.r2dbc.spi.Connection
import io.r2dbc.spi.R2dbcTimeoutException
import org.vaxcer.core.ConnectionPoolObserver
import org.vaxcer.core.ConnectionPoolObserver.Outcome
import org.junit.jupiter.api.Test
import reactor.core.publisher.BaseSubscriber
import reactor.core.publisher.Mono
import java.util.Optional
import java.util.concurrent.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ObservedConnectionFactoryTest {
    private val outcomes = mutableListOf<Outcome>()
    private val observer = object : ConnectionPoolObserver {
        override fun observe(pool: ConnectionPoolObserver.Pool) = Unit
        override fun acquisition(outcome: Outcome, elapsedNanos: Long) {
            outcomes += outcome
        }
    }

    private fun acquisition(source: Mono<Connection>): Mono<Connection> {
        val pool = mockk<ConnectionPool> {
            every { metrics } returns Optional.empty()
            every { create() } returns source
        }
        return ObservedConnectionFactory(pool, observer).create()
    }

    @Test
    fun `each subscription records success before use even when the caller cancels during handoff`() {
        val connection = mockk<Connection>()
        val request = acquisition(Mono.just(connection))
        assertTrue(outcomes.isEmpty())

        var atHandoff: Outcome? = null
        request.subscribe(object : BaseSubscriber<Connection>() {
            override fun hookOnNext(value: Connection) {
                atHandoff = outcomes.singleOrNull()
                cancel()
            }
        })
        assertEquals(Outcome.SUCCESS, atHandoff)
        assertSame(connection, request.block())
        assertEquals(listOf(Outcome.SUCCESS, Outcome.SUCCESS), outcomes)
    }

    @Test
    fun `only cancellation by the subscriber counts as cancelled`() {
        val timeout = R2dbcTimeoutException("Pool exhausted")
        assertSame(timeout, assertFailsWith<R2dbcTimeoutException> { acquisition(Mono.error(timeout)).block() })
        val failure = CancellationException("Driver cancelled the operation")
        assertSame(failure, assertFailsWith<CancellationException> { acquisition(Mono.error(failure)).block() })
        val waiting = acquisition(Mono.never()).subscribe()
        waiting.dispose()
        waiting.dispose()

        assertEquals(listOf(Outcome.TIMEOUT, Outcome.ERROR, Outcome.CANCELLED), outcomes)
    }

    @Test
    fun `a pool failure is reported once and reaches the caller unchanged`() {
        val error = IllegalStateException("Pool closed")
        assertSame(error, assertFailsWith<IllegalStateException> { acquisition(Mono.error(error)).block() })
        assertEquals(listOf(Outcome.ERROR), outcomes)
    }
}
