package org.vaxcer.core.container

import org.vaxcer.core.ConditionalOnProperty
import org.vaxcer.core.ConfigurationProperties
import org.vaxcer.core.Profile
import org.vaxcer.core.Value
import org.vaxcer.core.Vaxel
import org.vaxcer.core.env.Environment
import org.vaxcer.core.Configuration
import org.vaxcer.core.Primary
import org.vaxcer.core.Qualifier
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.full.createType
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.hasAnnotation
import kotlin.reflect.full.isSubtypeOf
import kotlin.reflect.full.memberFunctions
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/** Builds a [VaxelDefinition] by reflection at startup. */
internal class ReflectiveVaxels(private val environment: Environment) {

    fun definitionsFor(type: KClass<*>): List<VaxelDefinition> {
        if (!conditionsMatch(type.annotations)) return emptyList()
        val main = forClass(type)
        if (!type.hasAnnotation<Configuration>()) return listOf(main)
        val factories = type.memberFunctions.mapNotNull { function ->
            val factory = function.findAnnotation<Vaxel>() ?: return@mapNotNull null
            if (!conditionsMatch(function.annotations)) return@mapNotNull null
            forFactoryMethod(main, function, factory.name.ifBlank { function.name })
        }
        return listOf(main) + factories
    }

    private fun conditionsMatch(annotations: List<Annotation>): Boolean {
        for (annotation in annotations) {
            when (annotation) {
                is Profile -> if (!VaxelSupport.profileMatches(environment, annotation.value)) return false
                is ConditionalOnProperty ->
                    if (!VaxelSupport.propertyMatches(environment, annotation.name, annotation.havingValue, annotation.matchIfMissing)) return false
            }
        }
        return true
    }

    private fun forClass(type: KClass<*>): VaxelDefinition {
        if (type.isAbstract || type.java.isInterface) throw VaxelCreationException("Cannot register an abstract class or interface as a Vaxel: ${type.qualifiedName}")
        val name = type.componentName() ?: defaultName(type)
        val source = type.qualifiedName ?: type.toString()

        type.findAnnotation<ConfigurationProperties>()?.let { annotation ->
            return VaxelDefinition(name, type, primary = type.hasAnnotation<Primary>(), source = source) {
                VaxelSupport.properties(environment, annotation.prefix, type, name)
            }
        }

        // Kotlin objects have no constructors. Reading objectInstance here would run their
        // initializer while tools such as shell help only need the declaration.
        if (type.constructors.isEmpty()) {
            return VaxelDefinition(name, type, primary = type.hasAnnotation<Primary>(), source = source) {
                type.objectInstance ?: throw VaxelCreationException("Cannot construct $source")
            }
        }

        val constructor = type.primaryConstructor
            ?: type.constructors.singleOrNull()
            ?: throw VaxelCreationException("$source has multiple constructors. Declare a primary constructor")
        constructor.isAccessible = true
        val parameters = constructor.parameters.map { it to injectionPointFor(it, "$source constructor parameter") }

        return VaxelDefinition(name, type, primary = type.hasAnnotation<Primary>(), source = source) { resolver ->
            constructor.callBy(resolveArguments(resolver, parameters))
        }
    }

    private fun forFactoryMethod(configuration: VaxelDefinition, function: KFunction<*>, name: String): VaxelDefinition {
        val source = "${configuration.source}.${function.name}()"
        if (function.isSuspend) throw VaxelCreationException("$source: factory methods cannot be suspend functions")
        if (function.returnType.isMarkedNullable) throw VaxelCreationException("$source: factory methods cannot return a nullable type")
        val returnType = function.returnType.classifier as? KClass<*>
            ?: throw VaxelCreationException("$source: cannot determine the return type")
        function.isAccessible = true

        val instanceParameter = function.parameters.first { it.kind == KParameter.Kind.INSTANCE }
        val parameters = function.parameters.filter { it.kind == KParameter.Kind.VALUE }
            .map { it to injectionPointFor(it, "$source parameter") }

        return VaxelDefinition(name, returnType, primary = function.hasAnnotation<Primary>(), source = source) { resolver ->
            val config = resolver.resolve(InjectionPoint(configuration.type, qualifier = configuration.name))!!
            val arguments = resolveArguments(resolver, parameters) + (instanceParameter to config)
            function.callBy(arguments) ?: throw VaxelCreationException("$source returned null")
        }
    }

    private fun resolveArguments(
        resolver: VaxelResolver,
        parameters: List<Pair<KParameter, InjectionPoint<*>>>,
    ): Map<KParameter, Any?> {
        val arguments = HashMap<KParameter, Any?>()
        for ((parameter, point) in parameters) {
            val value = if (point is ValuePoint) resolveValue(parameter, point) else resolver.resolve(point)
            when {
                value != null -> arguments[parameter] = value
                parameter.isOptional -> Unit // Use the default argument.
                else -> arguments[parameter] = null // nullable
            }
        }
        return arguments
    }

    private fun injectionPointFor(parameter: KParameter, owner: String): InjectionPoint<*> {
        val description = "$owner '${parameter.name}: ${parameter.type}'"
        parameter.findAnnotation<Value>()?.let { return ValuePoint(it.expression, description) }
        val qualifier = parameter.findAnnotation<Qualifier>()?.value
        val type = parameter.type
        val classifier = type.classifier as? KClass<*>
            ?: throw VaxelCreationException("$description: cannot inject a type variable")

        if (classifier in COLLECTION_TYPES) {
            val element = elementClass(type)
                ?: throw VaxelCreationException("$description: cannot determine the collection element type")
            val elementType = type.arguments.single().type
            if (elementType != null && elementType.arguments.any { it.type != null }) {
                return ElementPoint(element, qualifier, description, elementType)
            }
            return InjectionPoint(element, qualifier, multiple = true, description = description)
        }
        return InjectionPoint(
            type = classifier,
            qualifier = qualifier,
            optional = type.isMarkedNullable || parameter.isOptional,
            preferredName = parameter.name,
            description = description,
        )
    }

    /** Resolves an `@Value` parameter from configuration. */
    private class ValuePoint(val expression: String, description: String) :
        InjectionPoint<Any>(Any::class, description = description)

    private fun resolveValue(parameter: KParameter, point: ValuePoint): Any? =
        VaxelSupport.value(environment, point.expression, parameter.type, optional = parameter.isOptional, description = point.description)

    private fun elementClass(type: KType): KClass<*>? = VaxelSupport.elementClass(type)

    private fun defaultName(type: KClass<*>): String {
        val simple = type.simpleName ?: return type.java.name
        return simple.replaceFirstChar { it.lowercase() }
    }

    private companion object {
        val COLLECTION_TYPES: Set<KClass<*>> = setOf(List::class, Collection::class, Iterable::class)
    }
}

/** A collection injection point that receives only the Vaxels whose classes implement [element], such as `Store<Order>`. */
internal class ElementPoint<T : Any>(type: KClass<T>, qualifier: String?, description: String, private val element: KType) :
    InjectionPoint<T>(type, qualifier, multiple = true, description = description) {

    /**
     * Creates the [candidates] that fit [element] and skips the others.
     * A candidate whose definition keeps a type parameter, such as a factory method that returns `Store<Order>`, is created and checked by its class.
     */
    fun select(candidates: List<VaxelDefinition>, create: (VaxelDefinition) -> Any): List<Any> =
        candidates.mapNotNull { definition ->
            when (fits(definition.type)) {
                true -> create(definition)
                false -> null
                null -> create(definition).takeIf(::accepts)
            }
        }

    private fun accepts(instance: Any): Boolean {
        val type = instance::class
        fits(type)?.let { return it }
        if (qualifier != null) return true // The Vaxel name selects it.
        throw VaxelCreationException(
            "$description: cannot check the type arguments of ${type.qualifiedName ?: type.java.name}. " +
                "Declare its type arguments in a class or select the Vaxel with @Qualifier",
        )
    }

    /** Null if the class keeps a type parameter. */
    private fun fits(type: KClass<*>): Boolean? =
        runCatching { type.takeIf { it.typeParameters.isEmpty() }?.createType() }.getOrNull()?.isSubtypeOf(element)
}
