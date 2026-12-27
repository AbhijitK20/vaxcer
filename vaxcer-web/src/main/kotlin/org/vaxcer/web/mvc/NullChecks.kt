package org.vaxcer.web.mvc

import kotlinx.serialization.SerialName
import kotlinx.serialization.Transient
import org.vaxcer.web.error.BindingException
import java.lang.reflect.Field
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KType
import kotlin.reflect.KTypeParameter
import kotlin.reflect.KTypeProjection
import kotlin.reflect.KVariance
import kotlin.reflect.full.createType
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.full.withNullability
import kotlin.reflect.jvm.javaField

/** Finds a null in a decoded value where the Kotlin type does not allow one. */
internal fun interface NullCheck {
    /** Returns the path of the first invalid null, such as `[0]` or `.member.name`, or null if there is none. */
    fun find(value: Any): String?

    fun verify(value: Any) {
        find(value)?.let { throw BindingException("Missing or invalid value at '${it.removePrefix(".")}' in JSON body") }
    }
}

/**
 * Builds checks for custom codecs at startup. A Java type cannot distinguish `List<String>` from `List<String?>`.
 * Checks follow declared types. They do not cover properties that only a polymorphic subtype declares.
 */
internal class NullChecks {
    private val classes = HashMap<KType, NullCheck?>()

    /** Returns null if a value of [type] needs no check. */
    fun forType(type: KType): NullCheck? {
        val classifier = type.classifier as? KClass<*> ?: return null
        val arguments = type.arguments.map { projection -> projection.type.takeIf { projection.variance != KVariance.IN } }
        val java = classifier.java
        return when {
            java.isArray || Collection::class.java.isAssignableFrom(java) -> elements(slot(arguments.singleOrNull()) ?: return null)
            Map::class.java.isAssignableFrom(java) -> entries(slot(arguments.getOrNull(1)) ?: return null)
            // Java types declare no nullability. A value class field holds the unwrapped value.
            !java.isAnnotationPresent(Metadata::class.java) || classifier.isValue -> null
            else -> properties(type.withNullability(false), classifier, arguments)
        }
    }

    private class Slot(val rejectsNull: Boolean, val nested: NullCheck?) {
        fun find(value: Any?): String? = if (value == null) "".takeIf { rejectsNull } else nested?.find(value)
    }

    private fun slot(type: KType?, rejectsNull: Boolean = type?.classifier is KClass<*> && !type.isMarkedNullable): Slot? {
        val nested = type?.let(::forType)
        return if (rejectsNull || nested != null) Slot(rejectsNull, nested) else null
    }

    private fun elements(slot: Slot) = NullCheck { value ->
        val elements = if (value is Array<*>) value.iterator() else (value as Collection<*>).iterator()
        var index = 0
        for (element in elements) {
            slot.find(element)?.let { return@NullCheck "[$index]$it" }
            index++
        }
        null
    }

    private fun entries(slot: Slot) = NullCheck { value ->
        // Keep client-supplied map keys out of error messages, as in KotlinxJsonCodec.
        (value as Map<*, *>).values.firstNotNullOfOrNull { entry -> slot.find(entry)?.let { "[*]$it" } }
    }

    private class Property(val name: String, val field: Field, val slot: Slot)

    private fun properties(type: KType, classifier: KClass<*>, arguments: List<KType?>): NullCheck? {
        if (type in classes) return classes[type]
        val properties = ArrayList<Property>()
        // Register the check first so that a recursive type refers to it.
        classes[type] = NullCheck { value ->
            properties.firstNotNullOfOrNull { property -> property.slot.find(property.field.get(value))?.let { ".${property.name}$it" } }
        }
        val bindings = classifier.typeParameters.zip(arguments).toMap()
        val parameters = classifier.primaryConstructor?.parameters.orEmpty().map { it.name }.toSet()
        for (property in classifier.memberProperties) {
            // A codec can set mutable properties after construction.
            if (property.name !in parameters && property !is KMutableProperty1<*, *>) continue
            if (property.findAnnotation<Transient>() != null) continue
            // The field of a delegated property holds the delegate, not the value.
            val field = property.javaField?.takeIf { it.name == property.name } ?: continue
            val bound = property.returnType.substitute(bindings)
            // A null lateinit field can mean that the body omitted it.
            val generic = property.returnType.classifier is KTypeParameter && bound.classifier is KClass<*> && !bound.isMarkedNullable &&
                !property.isLateinit
            val slot = slot(bound, rejectsNull = generic) ?: continue
            field.isAccessible = true
            properties += Property(property.findAnnotation<SerialName>()?.value ?: property.name, field, slot)
        }
        if (properties.isEmpty()) classes[type] = null
        return classes[type]
    }
}

/** Replaces type parameters with their [bindings]. A null binding leaves the parameter unchanged. */
internal fun KType.substitute(bindings: Map<KTypeParameter, KType?>): KType {
    if (bindings.isEmpty()) return this
    val classifier = classifier ?: return this
    if (classifier is KTypeParameter) {
        val bound = bindings[classifier] ?: return this
        return if (isMarkedNullable) bound.withNullability(true) else bound
    }
    val substituted = arguments.map { projection ->
        val argument = projection.type ?: return@map projection
        KTypeProjection(projection.variance, argument.substitute(bindings))
    }
    return if (substituted == arguments) this else classifier.createType(substituted, isMarkedNullable, annotations)
}
