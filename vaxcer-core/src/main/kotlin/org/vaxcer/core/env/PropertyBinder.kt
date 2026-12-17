package org.vaxcer.core.env

import org.vaxcer.core.convert.StringConverters
import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.KType
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/** Converts a property tree to Kotlin types. Errors include the full property path. */
internal class PropertyBinder(private val environment: Environment) {

    /** Returns null for an absent node or an empty non-string scalar lookup. */
    fun bindOrNull(path: String, node: PropertyNode?, type: KType): Any? {
        if (node == null || node.isEmpty) return null
        return bind(path, node, type, emptyAsNull = true)
    }

    fun bindObject(path: String, node: PropertyNode?, type: KClass<*>): Any = constructObject(path, node, type)

    private fun bind(path: String, node: PropertyNode, type: KType, emptyAsNull: Boolean = type.isMarkedNullable): Any? {
        val classifier = type.classifier as? KClass<*>
            ?: throw ConfigurationException("Property '$path': cannot bind a type variable")

        StringConverters.converterFor(classifier)?.let { converter ->
            val text = scalar(path, node) ?: return null
            if (emptyAsNull && text.isEmpty() && classifier != String::class) return null
            return convert(path, text, classifier, converter)
        }

        return when (classifier) {
            List::class, Collection::class, Iterable::class -> bindCollection(path, node, type)
            Set::class -> bindCollection(path, node, type).toSet()
            Map::class -> bindMap(path, node, type)
            else -> constructObject(path, node, classifier)
        }
    }

    private fun scalar(path: String, node: PropertyNode): String? {
        val entry = node.entry
        if (entry == null) {
            if (node.isEmpty) return null
            throw ConfigurationException("Property '$path' must be a scalar but has child keys")
        }
        return environment.resolve(entry)
    }

    private fun bindCollection(path: String, node: PropertyNode, type: KType): List<Any?> {
        val elementType = type.arguments.singleOrNull()?.type
            ?: throw ConfigurationException("Property '$path': cannot determine the list element type")
        if (node.indices.isNotEmpty()) {
            return node.indices.map { (index, child) -> bind("$path[$index]", child, elementType) }
        }
        // Accept comma-separated scalars so environment variables can supply lists.
        val text = node.entry?.let { environment.resolve(it) }
            ?: throw ConfigurationException("Property '$path' must be a list")
        if (text.isBlank()) return emptyList()
        val elementClass = elementType.classifier as? KClass<*>
        val converter = elementClass?.let { StringConverters.converterFor(it) }
            ?: throw ConfigurationException("Property '$path': comma-separated values require a list of simple types")
        return text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            .mapIndexed { i, item -> convert("$path[$i]", item, elementClass, converter) }
    }

    private fun bindMap(path: String, node: PropertyNode, type: KType): Map<String, Any?> {
        val keyClass = type.arguments.getOrNull(0)?.type?.classifier
        if (keyClass != String::class) throw ConfigurationException("Property '$path': map keys must be strings")
        val valueType = type.arguments.getOrNull(1)?.type
            ?: throw ConfigurationException("Property '$path': cannot determine the map value type")
        if (valueType.classifier == String::class) return bindStringMap(path, node)
        val result = LinkedHashMap<String, Any?>()
        for ((_, pair) in node.names) {
            val (name, child) = pair
            result[name] = bind("$path.$name", child, valueType)
        }
        for ((index, child) in node.indices) result[index.toString()] = bind("$path[$index]", child, valueType)
        return result
    }

    private fun bindStringMap(path: String, node: PropertyNode): Map<String, String> {
        val entries = LinkedHashMap<String, Pair<String, Environment.Entry>>()
        fun collect(name: String, child: PropertyNode) {
            child.entry?.let { entry ->
                val canonical = PropertyKeys.canonical(name)
                val previous = entries[canonical]
                if (previous == null || entry.order < previous.second.order) entries[canonical] = name to entry
            }
            if (child.entry == null && child.indices.isNotEmpty()) {
                throw ConfigurationException("Property '$path.$name' must be a string but is a list")
            }
            for ((part, nested) in child.names.values) collect("$name.$part", nested)
        }
        for ((name, child) in node.names.values) collect(name, child)
        for ((index, child) in node.indices) collect(index.toString(), child)
        return entries.values.associate { (name, entry) -> name to environment.resolve(entry) }
    }

    private fun constructObject(path: String, node: PropertyNode?, type: KClass<*>): Any {
        type.objectInstance?.let { return it }
        val constructor = type.primaryConstructor
            ?: throw ConfigurationException("Cannot bind property '$path': ${type.simpleName} has no primary constructor")
        constructor.isAccessible = true
        if (node?.entry != null && node.names.isEmpty()) {
            throw ConfigurationException("Property '$path' must be a ${type.simpleName} object but is a scalar")
        }

        val arguments = HashMap<KParameter, Any?>()
        for (parameter in constructor.parameters) {
            val name = parameter.name ?: continue
            val childPath = if (path.isEmpty()) name else "$path.${toKebab(name)}"
            val child = node?.names?.get(PropertyKeys.canonical(name))?.second
            val value = if (child == null || child.isEmpty) {
                defaultForMissing(childPath, parameter) ?: continue
            } else {
                bind(childPath, child, parameter.type)
            }
            if (value === NULL) arguments[parameter] = null else arguments[parameter] = value
        }
        return try {
            constructor.callBy(arguments)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            val cause = e.targetException
            throw ConfigurationException("Cannot construct ${type.simpleName} from property '$path': ${cause.message}", cause)
        }
    }

    /** For missing values, omit default arguments, use NULL for nullable types, bind an empty object for nested types, or fail. */
    private fun defaultForMissing(path: String, parameter: KParameter): Any? {
        if (parameter.isOptional) return null
        if (parameter.type.isMarkedNullable) return NULL
        val classifier = parameter.type.classifier as? KClass<*>
        when (classifier) {
            List::class, Collection::class, Iterable::class -> return emptyList<Any>()
            Set::class -> return emptySet<Any>()
            Map::class -> return emptyMap<String, Any>()
        }
        if (classifier != null && !StringConverters.isSimple(classifier) && classifier.primaryConstructor?.parameters?.all { it.isOptional || it.type.isMarkedNullable } == true) {
            return constructObject(path, null, classifier)
        }
        throw ConfigurationException("Missing required property '$path'")
    }

    private fun convert(path: String, text: String, type: KClass<*>, converter: (String) -> Any): Any =
        try {
            converter(text)
        } catch (_: Exception) {
            // Converter exceptions can contain the complete input.
            throw ConfigurationException("Cannot convert property '$path' to ${type.simpleName}")
        }

    private fun toKebab(name: String) = name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

    private companion object {
        val NULL = Any()
    }
}
