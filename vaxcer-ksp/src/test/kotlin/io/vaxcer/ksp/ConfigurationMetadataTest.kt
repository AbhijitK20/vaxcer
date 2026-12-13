package io.vaxcer.ksp

import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfigurationMetadataTest {
    @Test
    fun `when a key has a default or accepts null or an empty binding then it is optional`() {
        val key = ConfigurationKey("payment.url", "kotlin.String", nullable = false, hasDefault = false)
        assertTrue(key.required)
        assertFalse(key.copy(nullable = true).required)
        assertFalse(key.copy(hasDefault = true).required)
        assertFalse(key.copy(emptyBinding = true).required)
    }

    @Test
    fun `when a key is nested then its name uses the binder's kebab case`() {
        assertEquals("payment.retry.max-attempts", propertyPath("payment.retry", "maxAttempts"))
        assertEquals("server.http2-port", propertyPath("server", "http2Port"))
    }

    @Test
    fun `when a description spans lines then it remains a single JSON string`() {
        val key = ConfigurationKey(
            "app.mode", "sample.Mode", nullable = true, hasDefault = false,
            enumValues = listOf("AUTO", "MANUAL"), description = "Select \"AUTO\"\nor MANUAL.",
        )
        val json = key.render()
        assertContains(json, """"description": "Select \"AUTO\"\u000aor MANUAL."""")
        assertContains(json, """"enumValues": ["AUTO", "MANUAL"]""")
        assertContains(json, """"nullable": true, "hasDefault": false""")
    }
}
