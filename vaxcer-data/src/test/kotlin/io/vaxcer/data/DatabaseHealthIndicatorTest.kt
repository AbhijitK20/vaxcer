package io.vaxcer.data

import io.mockk.every
import io.mockk.mockk
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ValidationDepth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactive.asPublisher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

class DatabaseHealthIndicatorTest {
    @Test
    fun `cancelling a readiness check during validation returns its connection to the pool`() = runBlocking {
        val validating = CompletableDeferred<Unit>()
        val closeRequested = CompletableDeferred<Unit>()
        val finishClose = CompletableDeferred<Unit>()
        var released = false
        val connection = mockk<Connection>()
        every { connection.validate(ValidationDepth.REMOTE) } returns flow<Boolean> {
            validating.complete(Unit)
            awaitCancellation()
        }.asPublisher()
        every { connection.close() } answers {
            closeRequested.complete(Unit)
            flow<Void> {
                finishClose.await()
                released = true
            }.asPublisher()
        }
        val factory = mockk<ConnectionFactory> { every { create() } returns flowOf(connection).asPublisher() }
        val database = mockk<Database> { every { connectionFactory } returns factory }

        val check = launch { DatabaseHealthIndicator(database).check() }
        validating.await()
        check.cancel()
        closeRequested.await()
        finishClose.complete(Unit)
        check.join()

        assertTrue(check.isCancelled)
        assertTrue(released)
    }
}
