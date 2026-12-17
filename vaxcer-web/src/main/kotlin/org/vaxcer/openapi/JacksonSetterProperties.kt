package org.vaxcer.openapi

import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import tools.jackson.databind.json.JsonMapper
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty
import kotlin.reflect.KType
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.valueParameters
import kotlin.reflect.jvm.javaSetter
import kotlin.reflect.jvm.kotlinFunction
import kotlin.reflect.jvm.kotlinProperty

internal data class JacksonSetterProperty(
    val internalName: String,
    val name: String,
    val outputName: String?,
    val writeOnly: Boolean,
    val type: KType,
    val annotations: List<Annotation>,
    val acceptsNull: Boolean?,
)

/** Looks up explicit Jackson inputs and the names Jackson writes for the same properties. */
internal fun jacksonSetterProperties(classifier: KClass<*>, mapper: JsonMapper): List<JacksonSetterProperty> {
    val type = mapper.constructType(classifier.java)
    val reader = mapper.deserializationConfig().classIntrospectorInstance()
    val annotated = reader.introspectClassAnnotations(type)
    if (annotated.memberMethods().none { it.hasAnnotation(JsonSetter::class.java) } &&
        annotated.fields().none { it.hasAnnotation(JsonSetter::class.java) }) return emptyList()

    val writer = mapper.serializationConfig().classIntrospectorInstance()
    val outputs = writer.introspectForSerialization(type, writer.introspectClassAnnotations(type))
        .findProperties().filter { it.couldSerialize() }.associate { it.internalName to it.name }
    return reader.introspectForDeserialization(type, annotated).findProperties().mapNotNull { input ->
        val method = input.setter
        val field = input.field
        val setter = method?.getAnnotation(JsonSetter::class.java) ?: field?.getAnnotation(JsonSetter::class.java) ?: return@mapNotNull null
        val parameter = method?.annotated?.kotlinFunction?.valueParameters?.singleOrNull()
        val property = field?.annotated?.kotlinProperty ?: classifier.memberProperties
            .filterIsInstance<KMutableProperty<*>>().find { method != null && it.javaSetter == method.annotated }
        val inputType = parameter?.type ?: property?.returnType ?: return@mapNotNull null
        val annotations = (parameter?.annotations.orEmpty() + property?.annotations.orEmpty() + field?.annotated?.annotations.orEmpty()).distinct()
        val acceptsNull = when (setter.nulls) {
            Nulls.FAIL -> false
            Nulls.SKIP, Nulls.AS_EMPTY -> true
            else -> null
        }
        JacksonSetterProperty(input.internalName, input.name, outputs[input.internalName], input.name !in outputs.values, inputType, annotations, acceptsNull)
    }
}
