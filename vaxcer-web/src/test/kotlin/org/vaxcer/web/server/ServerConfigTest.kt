package org.vaxcer.web.server

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerConfigTest {
    @Test
    fun `when a response media type matches a configured type or wildcard then compression is permitted`() {
        val config = CompressionConfig(mimeTypes = setOf("application/json", "text/*"))
        assertTrue(config.compresses("application/json; charset=UTF-8"))
        assertTrue(config.compresses("TEXT/CSV"))
        assertFalse(config.compresses("image/png"))
        assertFalse(config.compresses(null))
        assertFalse(CompressionConfig().compresses("text/event-stream"))
    }

    @Test
    fun `when TLS key sources are configured then exactly one complete source is required`() {
        assertFailsWith<IllegalArgumentException> { SslConfig() }
        assertFailsWith<IllegalArgumentException> { SslConfig(certificateChain = Path.of("cert.pem")) }
        assertFailsWith<IllegalArgumentException> { SslConfig(certificateChain = Path.of("c"), privateKey = Path.of("k"), keyStore = Path.of("s")) }
        SslConfig(keyStore = Path.of("store.p12"))
    }
}
