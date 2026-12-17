package org.vaxcer.runtime

import org.junit.jupiter.api.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class BlockingMonitorTest {
    @Test
    fun `when a segment stays blocked then the report identifies its thread and stack`() {
        val reports = LinkedBlockingQueue<BlockedThreadEvent>()
        BlockingMonitor(50.milliseconds) { reports.add(it) }.use { monitor ->
            val event = monitor.monitored { assertNotNull(reports.poll(5, TimeUnit.SECONDS)) }
            assertEquals(Thread.currentThread(), event.thread)
            assertTrue(event.blockedFor >= monitor.threshold)
            assertTrue(event.stackTrace.any { it.className == javaClass.name })
        }
    }

    @Test
    fun `when a nested segment ends then the outer segment remains active`() {
        BlockingMonitor(60.seconds).use { monitor ->
            monitor.monitored {
                monitor.monitored { }
                assertFalse(monitor.enter())
            }
            assertTrue(monitor.enter())
            monitor.exit(true)
        }
    }

    @Test
    fun `when monitored work throws then the next segment can start`() {
        BlockingMonitor(60.seconds).use { monitor ->
            assertFailsWith<IllegalStateException> { monitor.monitored { error("Task failed") } }
            assertTrue(monitor.enter())
            monitor.exit(true)
        }
    }
}
