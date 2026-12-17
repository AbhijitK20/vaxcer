package org.vaxcer

import org.vaxcer.core.env.Environment
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class FrameworkPropertiesTest {
    @Test
    fun `when limits are configured then server and worker settings use their own keys`() {
        val settings = VaxcerBuilder().resolveSettings(Environment.of(
            "vaxcer.server.max-concurrent-requests" to "17",
            "vaxcer.server.response-write-timeout" to "3s",
            "vaxcer.blocking.max-pending" to "0",
            "vaxcer.blocking.queue-timeout" to "125ms",
        ))
        val config = settings.serverConfig(false)
        assertEquals(17, config.maxConcurrentRequests)
        assertEquals(3.seconds, config.responseWriteTimeout)
        assertEquals(0, settings.blocking.maxPending)
        assertEquals(125.milliseconds, settings.blocking.queueTimeout)
    }

    @Test
    fun `when a request limit is zero or a write timeout is negative then configuration fails`() {
        for (entry in listOf("max-concurrent-requests" to "0", "response-write-timeout" to "-1s")) {
            assertFailsWith<IllegalArgumentException> {
                VaxcerBuilder().resolveSettings(Environment.of("vaxcer.server.${entry.first}" to entry.second)).serverConfig(false)
            }
        }
    }

    @Test
    fun `when TLS is enabled then settings expose the key store and mask passwords`() {
        val properties = SslProperties(enabled = true, keyStore = "/etc/tls/server.p12", keyStorePassword = "secret", privateKeyPassword = "secret")
        assertEquals(Path.of("/etc/tls/server.p12"), properties.toConfig()!!.keyStore)
        assertNull(properties.copy(enabled = false).toConfig())
        assertFalse(properties.toString().contains("secret"))
    }

    @Test
    fun `when immediate shutdown is configured then only a builder override grants a grace period`() {
        val server = ServerProperties(shutdown = ShutdownMode.IMMEDIATE)
        val builder = VaxcerBuilder()
        fun settings() = VaxcerBuilder.Settings(Environment.empty(), server, builder, BlockingProperties())

        assertEquals(Duration.ZERO, settings().shutdownGracePeriod)
        builder.shutdownGracePeriod = 3.seconds
        assertEquals(3.seconds, settings().shutdownGracePeriod)
    }
}
