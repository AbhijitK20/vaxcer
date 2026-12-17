package org.vaxcer

import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.web.mvc.ControllerRegistrar
import org.vaxcer.web.validation.BodyValidator
import org.vaxcer.web.validation.JakartaBodyValidator
import org.vaxcer.web.mvc.validateParametersWith
import jakarta.validation.Validator
import jakarta.validation.ValidatorFactory

/** Keeps optional Jakarta types off the application startup path when validation is absent. */
internal object ValidationSupport {
    private val apiAvailable = isPresent("jakarta.validation.Validation")

    fun isAvailable(): Boolean = apiAvailable && isPresent("org.hibernate.validator.HibernateValidator")

    fun registerDefaults(container: VaxelContainer) {
        container.register(VaxelDefinition("jakartaValidator", Validator::class, fallback = true, source = "Vaxcer default") { resolver ->
            val supplied = resolver.resolve(InjectionPoint(ValidatorFactory::class, optional = true))
            supplied?.validator ?: JakartaBodyValidator.createDefaultValidator()
        })
        container.register(VaxelDefinition("bodyValidator", JakartaBodyValidator::class, fallbackFor = BodyValidator::class, source = "Vaxcer default") { resolver ->
            JakartaBodyValidator(resolver.resolve(InjectionPoint(Validator::class))!!)
        })
    }

    fun bodyValidator(container: VaxelContainer): BodyValidator? {
        val body = container.getOrNull<BodyValidator>()
        if (body != null || !apiAvailable) return body
        return container.getOrNull<Validator>()?.let(::JakartaBodyValidator)
    }

    fun configure(registrar: ControllerRegistrar, container: VaxelContainer) {
        if (apiAvailable) container.getOrNull<Validator>()?.let { registrar.validateParametersWith(it) }
    }

    private fun isPresent(className: String): Boolean =
        runCatching { Class.forName(className, false, ValidationSupport::class.java.classLoader) }.isSuccess
}
