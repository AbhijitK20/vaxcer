package org.vaxcer.ksp

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeArgument
import com.google.devtools.ksp.symbol.KSTypeParameter
import io.mockk.every
import io.mockk.mockk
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
    fun `when an alias or its use accepts null then the expanded property is nullable`() {
        val string = declaration("kotlin.String")
        val note = alias(typeOf(string, nullable = true))
        assertTrue(typeOf(note).configurationType().nullable)
        assertTrue(typeOf(alias(typeOf(string)), nullable = true).configurationType().nullable)
    }

    @Test
    fun `when an alias binds a map value to a collection then nested keys keep both placeholders`() {
        val parameter = mockk<KSTypeParameter>()
        val named = alias(typeOf(declaration("kotlin.collections.Map"), typeOf(declaration("kotlin.String")), typeOf(parameter)), parameter)
        val endpoint = declaration("sample.Endpoint")
        val endpoints = alias(typeOf(declaration("kotlin.collections.MutableCollection"), typeOf(endpoint)))
        val type = typeOf(named, typeOf(endpoints, nullable = true)).configurationType()

        assertEquals("kotlin.collections.Map<kotlin.String, kotlin.collections.MutableCollection<sample.Endpoint>?>", type.label())
        assertEquals(endpoint to "app.servers.*[]", type.element("app.servers"))
    }

    private fun declaration(name: String) = mockk<KSClassDeclaration> {
        every { qualifiedName!!.asString() } returns name
    }

    private fun alias(target: KSType, vararg parameters: KSTypeParameter) = mockk<KSTypeAlias> {
        every { type.resolve() } returns target
        every { typeParameters } returns parameters.toList()
    }

    private fun typeOf(owner: KSDeclaration, vararg types: KSType, nullable: Boolean = false): KSType {
        val args = types.map { item -> mockk<KSTypeArgument> { every { type!!.resolve() } returns item } }
        return mockk {
            every { declaration } returns owner
            every { arguments } returns args
            every { isMarkedNullable } returns nullable
        }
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
