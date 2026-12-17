package org.vaxcer

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.core.container.VaxelContainer
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ContextShutdownTest {
    private val events = mutableListOf<String>()
    private val shutdown = ContextShutdown(mockk<VaxelContainer> {
        every { close() } answers { events += "close" }
    })

    @Test
    fun `shutdown waits for task cleanup and closes the container only once`() = runTest {
        val task = launch {
            try {
                awaitCancellation()
            } finally {
                events += "cleanup"
            }
        }
        yield()
        shutdown.stop(task)
        shutdown.close()

        assertTrue(task.isCancelled)
        assertEquals(listOf("cleanup", "close"), events)
    }

    @Test
    fun `shutdown closes the container when the task exceeds the grace period`() = runTest {
        val task = launch {
            withContext(NonCancellable) { delay(30.seconds) }
        }
        yield()
        shutdown.stop(task)

        assertFalse(task.isCompleted)
        assertEquals(listOf("close"), events)
    }
}
