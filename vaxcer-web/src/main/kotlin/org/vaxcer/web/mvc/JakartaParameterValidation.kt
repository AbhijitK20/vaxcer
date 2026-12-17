package org.vaxcer.web.mvc

import org.vaxcer.web.annotation.RequestBody
import org.vaxcer.web.validation.BodyValidator
import org.vaxcer.web.validation.JakartaBodyValidator
import org.vaxcer.web.validation.FieldError
import org.vaxcer.web.validation.ValidationException
import jakarta.validation.ElementKind
import jakarta.validation.Path
import jakarta.validation.Validator
import java.lang.reflect.Method

/** Enables Jakarta constraints on converted HTTP parameters of subsequently registered controllers. */
public fun ControllerRegistrar.validateParametersWith(validator: Validator) {
    parameterValidation = JakartaParameterValidation(validator)
}

internal class BoundParameterValidation(
    private val validator: Validator,
    private val cascadedBodies: Set<Int>,
    private val validateArguments: (Array<Any?>) -> Unit,
) {
    fun validate(arguments: Array<Any?>): Unit = validateArguments(arguments)

    fun validatesBody(index: Int, bodyValidator: BodyValidator?): Boolean =
        index in cascadedBodies && (bodyValidator == null || bodyValidator is JakartaBodyValidator && bodyValidator.uses(validator))
}

internal class JakartaParameterValidation(private val validator: Validator) {
    val bodyValidator: BodyValidator = JakartaBodyValidator(validator)

    fun bind(
        controller: Any,
        method: Method,
        names: List<String?>,
        parameters: List<MethodParameter>,
        binderCascades: Set<Int>,
    ): BoundParameterValidation? {
        val descriptor = validator.getConstraintsForClass(controller.javaClass)
            .getConstraintsForMethod(method.name, *method.parameterTypes)
            ?: return null
        val constrained = descriptor.parameterDescriptors.filter { it.hasConstraints() || it.constrainedContainerElementTypes.isNotEmpty() }
        if (constrained.none { names.getOrNull(it.index) != null }) return null
        check(!descriptor.crossParameterDescriptor.hasConstraints()) {
            "${method.name}: cross-parameter constraints are unsupported on HTTP handlers"
        }
        check(constrained.all { names.getOrNull(it.index) != null }) {
            "${method.name}: place direct HTTP parameter constraints on path, query, header, or body parameters"
        }
        val direct = constrained.map { it.index }.toSet()
        val cascaded = descriptor.parameterDescriptors.filter { it.isCascaded }.map { it.index }
        val alreadyValidated = cascaded.filter { it !in direct && (names.getOrNull(it) == null || it in binderCascades) }
        val cascadedBodies = cascaded.filter { it !in alreadyValidated && parameters[it].annotation<RequestBody>() != null }.toSet()
        val executable = validator.forExecutables()
        return BoundParameterValidation(validator, cascadedBodies) { arguments ->
            // A suspend JVM method has one extra slot for its continuation. Kotlin resolves defaults at invocation.
            val values = arguments.copyOf(method.parameterCount)
            for (i in arguments.indices) if (arguments[i] === ArgumentBinder.Missing) values[i] = null
            // The body binder already applied the application's BodyValidator (per record for a stream).
            for (i in alreadyValidated) values[i] = null
            val errors = executable.validateParameters(controller, method, values).mapNotNull { violation ->
                val node = violation.propertyPath.firstOrNull { it.kind == ElementKind.PARAMETER }
                val index = node?.`as`(Path.ParameterNode::class.java)?.parameterIndex ?: return@mapNotNull null
                val name = names.getOrNull(index) ?: return@mapNotNull null
                val property = if (index in cascadedBodies) violation.propertyPath.toList().dropWhile { it != node }.drop(1) else emptyList()
                val field = if (property.isEmpty()) name else property.joinToString(".") { it.toString() }
                FieldError(field, violation.message)
            }.sortedWith(compareBy({ it.field }, { it.message }))
            if (errors.isNotEmpty()) throw ValidationException(errors)
        }
    }
}
