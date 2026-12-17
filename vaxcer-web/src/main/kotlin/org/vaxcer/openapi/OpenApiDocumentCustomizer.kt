package org.vaxcer.openapi

/** Edits the generated OpenAPI document before the module serves it. */
public fun interface OpenApiDocumentCustomizer {
    public fun customize(document: OpenApiDocument)
}

/**
 * A generated document that can be edited with Kotlin maps, lists, and JSON scalar values.
 * Each path segment selects a literal object key or a zero-based array index. An empty path selects the root.
 */
public class OpenApiDocument internal constructor(
    public val specVersion: String,
    generated: Map<String, Any?>,
) {
    private var root = copyObject(generated)

    /** Returns a detached copy of the value at [path], or null for a missing field, missing element, or JSON null. */
    public operator fun get(vararg path: String): Any? {
        var value: Any? = root
        for (key in path) {
            value = when (value) {
                is Map<*, *> -> value[key]
                is List<*> -> value.getOrNull(arrayIndex(key))
                else -> return null
            }
        }
        return copyValue(value)
    }

    /**
     * Merges [fields] into the object at [path]. Maps merge recursively.
     * Lists and scalar values, including null, replace the field.
     */
    public fun merge(vararg path: String, fields: Map<String, Any?>) {
        edit(path) { current ->
            val target = if (current === Missing) linkedMapOf() else requireNotNull(objectValue(current)) {
                "Expected an OpenAPI object at ${path.contentToString()}"
            }
            target.apply { mergeFields(this, fields) }
        }
    }

    /** Replaces an entire field. An empty [path] replaces the document with the supplied object. */
    public fun replace(vararg path: String, value: Any?) {
        edit(path) { copyValue(value) }
    }

    /** Appends one [value] to the array at [path]. An absent object field becomes a new array. */
    public fun append(vararg path: String, value: Any?) {
        edit(path) { current ->
            val target = if (current === Missing) mutableListOf() else requireNotNull(arrayValue(current)) {
                "Expected an OpenAPI array at ${path.contentToString()}"
            }
            target.apply { add(copyValue(value)) }
        }
    }

    /** Removes a field or array element, if present. */
    public fun remove(vararg path: String) {
        require(path.isNotEmpty()) { "Specify an OpenAPI field to remove" }
        edit(path, create = false) { Missing }
    }

    /** Merges fields into an operation. Use the exact HTTP method sent in the request, for example `GET`. */
    public fun operation(path: String, method: String, fields: Map<String, Any?>) {
        if (method in STANDARD_METHODS) {
            merge("paths", path, method.lowercase(), fields = fields)
        } else {
            merge("paths", path, "additionalOperations", method, fields = fields)
        }
    }

    /** Merges fields into a schema under `components.schemas`. */
    public fun schema(name: String, fields: Map<String, Any?>) {
        merge("components", "schemas", name, fields = fields)
    }

    internal fun build(): Map<String, Any?> {
        require("openapi" !in root || root["openapi"] == specVersion) {
            "The OpenAPI document version must match the configured version $specVersion"
        }
        root["openapi"] = specVersion
        return root
    }

    private fun edit(path: Array<out String>, create: Boolean = true, change: (Any?) -> Any?) {
        fun visit(current: Any?, depth: Int): Any? {
            if (depth == path.size) return change(current)
            if (current === Missing && !create) return Missing
            val key = path[depth]
            val array = arrayValue(current)
            if (array != null) {
                val index = arrayIndex(key)
                if (!create && index !in array.indices) return array
                require(index in array.indices) { "OpenAPI array index $index is out of bounds at ${path.contentToString()}" }
                val updated = visit(array[index], depth + 1)
                if (updated === Missing) array.removeAt(index) else array[index] = updated
                return array
            }
            val fields = if (current === Missing) linkedMapOf() else requireNotNull(objectValue(current)) {
                "Expected an OpenAPI object or array before '$key' in ${path.contentToString()}"
            }
            val updated = visit(fields.getOrDefault(key, Missing), depth + 1)
            if (updated === Missing) fields.remove(key) else fields[key] = updated
            return fields
        }
        root = requireNotNull(objectValue(visit(root, 0))) { "An OpenAPI document must be an object" }
    }

    private companion object {
        object Missing
        val STANDARD_METHODS = setOf("GET", "PUT", "POST", "DELETE", "OPTIONS", "HEAD", "PATCH", "TRACE", "QUERY")

        // copyValue creates all mutable containers and copyObject checks the object keys.
        @Suppress("UNCHECKED_CAST")
        fun objectValue(value: Any?): MutableMap<String, Any?>? = value as? MutableMap<String, Any?>

        @Suppress("UNCHECKED_CAST")
        fun arrayValue(value: Any?): MutableList<Any?>? = value as? MutableList<Any?>

        fun arrayIndex(key: String): Int = requireNotNull(key.toIntOrNull()?.takeIf { it >= 0 }) {
            "Expected a non-negative OpenAPI array index, got '$key'"
        }

        fun copyObject(source: Map<*, *>): MutableMap<String, Any?> =
            linkedMapOf<String, Any?>().apply { mergeFields(this, source) }

        fun mergeFields(target: MutableMap<String, Any?>, fields: Map<*, *>) {
            for ((key, value) in fields) {
                require(key is String) { "OpenAPI object keys must be strings" }
                val existing = objectValue(target[key])
                if (existing != null && value is Map<*, *>) mergeFields(existing, value)
                else target[key] = copyValue(value)
            }
        }

        fun copyValue(value: Any?): Any? = when (value) {
            is Map<*, *> -> copyObject(value)
            is List<*> -> value.mapTo(ArrayList(value.size), ::copyValue)
            is Double -> value.also { require(it.isFinite()) { "OpenAPI numbers must be finite" } }
            is Float -> value.also { require(it.isFinite()) { "OpenAPI numbers must be finite" } }
            null, is String, is Boolean, is Int, is Long, is Short, is Byte,
            is java.math.BigDecimal, is java.math.BigInteger -> value
            else -> throw IllegalArgumentException("Expected a JSON value in the OpenAPI document, got ${value::class.simpleName}")
        }
    }
}

/** Applies each customizer in order and keeps the version selected by the generator. */
internal fun customizeOpenApiDocument(
    generated: Map<String, Any?>,
    specVersion: String,
    customizers: List<OpenApiDocumentCustomizer>,
): Map<String, Any?> {
    if (customizers.isEmpty()) return generated
    val document = OpenApiDocument(specVersion, generated)
    customizers.forEach { it.customize(document) }
    return document.build()
}
