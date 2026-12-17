package org.vaxcer.web.validation

import io.mockk.mockk
import io.mockk.verify
import jakarta.validation.Validator
import jakarta.validation.ValidatorFactory
import org.junit.jupiter.api.Test

class JakartaBodyValidatorTest {
    @Test
    fun `when a managed validator is closed twice then it closes its own factory once`() {
        val factory = mockk<ValidatorFactory>(relaxUnitFun = true)
        val validator = JakartaBodyValidator.ManagedValidator(mockk<Validator>(), factory)
        validator.close()
        validator.close()
        verify(exactly = 1) { factory.close() }
    }

    @Test
    fun `when the adapter wraps an application validator then closing the adapter leaves the factory with its owner`() {
        val factory = mockk<ValidatorFactory>(relaxUnitFun = true)
        val validator = JakartaBodyValidator.ManagedValidator(mockk<Validator>(), factory)
        JakartaBodyValidator(validator).close()
        verify(exactly = 0) { factory.close() }
        validator.close()
    }
}
