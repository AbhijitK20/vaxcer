package org.vaxcer

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.web.validation.BodyValidator
import org.vaxcer.web.validation.FieldError
import jakarta.validation.Validator
import jakarta.validation.ValidatorFactory
import jakarta.validation.constraints.NotBlank
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ValidationSupportTest {
    class Payload(@field:NotBlank val value: String)

    @Test
    fun `when validation is available then a service and the default adapter can validate the same payload`() {
        VaxelContainer().use { container ->
            ValidationSupport.registerDefaults(container)
            container.refresh()
            val payload = Payload("")
            assertEquals("value", container.get<Validator>().validate(payload).single().propertyPath.toString())
            assertEquals("value", container.get<BodyValidator>().validate(payload).single().field)
        }
    }

    @Test
    fun `when an application supplies a validator then the body adapter reuses it`() {
        val supplied = mockk<Validator>()
        val payload = Payload("example")
        every { supplied.validate(payload) } returns emptySet()
        VaxelContainer().use { container ->
            ValidationSupport.registerDefaults(container)
            container.registerInstance("applicationValidator", supplied)
            container.refresh()
            assertSame(supplied, container.get<Validator>())
            assertEquals(emptyList(), container.get<BodyValidator>().validate(payload))
            verify(exactly = 1) { supplied.validate(payload) }
        }
    }

    @Test
    fun `when the app supplies a factory and a body adapter then the container uses both and closes the factory once`() {
        val factory = mockk<ValidatorFactory>(relaxUnitFun = true)
        val validator = mockk<Validator>()
        every { factory.validator } returns validator
        val body = BodyValidator { listOf(FieldError("custom", "invalid")) }
        val container = VaxelContainer()
        ValidationSupport.registerDefaults(container)
        container.registerInstance("applicationFactory", factory)
        container.registerInstance("applicationBody", body)
        container.refresh()
        assertSame(validator, container.get<Validator>())
        assertSame(body, container.get<BodyValidator>())
        container.close()
        container.close()
        verify(exactly = 1) { factory.close() }
    }
}
