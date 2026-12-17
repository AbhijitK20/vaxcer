package org.vaxcer.web.mvc

import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.full.findAnnotation

/** A handler parameter used by [ArgumentResolver] to select its binder at startup. */
public class MethodParameter internal constructor(
    public val parameter: KParameter,
    /** Handler description for error messages, for example `UserController.get()`. */
    public val handlerDescription: String,
) {
    public val name: String get() = parameter.name ?: "arg${parameter.index}"
    public val type: KType get() = parameter.type
    public val classifier: KClass<*>? get() = parameter.type.classifier as? KClass<*>
    public val isNullable: Boolean get() = parameter.type.isMarkedNullable

    /** Indicates a parameter with a default value. Return [ArgumentBinder.Missing] to select the default. */
    public val hasDefault: Boolean get() = parameter.isOptional

    public inline fun <reified A : Annotation> annotation(): A? = parameter.findAnnotation<A>()

    override fun toString(): String = "parameter '$name: $type' of $handlerDescription"
}
