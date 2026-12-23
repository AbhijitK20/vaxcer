package org.vaxcer.core.env

import org.vaxcer.core.convert.StringConverters
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.full.createType
import kotlin.reflect.typeOf

/**
 * Merged configuration. [sources] are ordered from highest to lowest priority.
 *
 * - The highest-priority source wins for each key. Keys ignore case and kebab, camel, or snake notation.
 * - A higher-priority list replaces the entire lower-priority list. Defining `a[0]` overrides every lower-priority `a[*]`.
 * - `${key}` and `${key:default}` expand at lookup time. Placeholders can also use environment variable names such as `${DB_PASSWORD}`.
 */
public class Environment internal constructor(
    sources: List<PropertySource>,
    public val activeProfiles: List<String>,
    private val environmentVariables: Map<String, String>,
    /** Loaded configuration file names in reading order, without their contents. */
    public val configurationFiles: List<String> = emptyList(),
) {
    internal class Entry(val key: String, val value: String, val order: Int, val isLiteral: Boolean = false)

    private val entries = LinkedHashMap<String, Entry>()

    init {
        val replacedLists = HashSet<String>()
        for (source in sources) {
            val definedLists = HashSet<String>()
            for ((key, value) in source.properties) {
                val canonical = PropertyKeys.canonical(key)
                if (canonical in entries || canonical in replacedLists) continue
                val roots = PropertyKeys.listRoots(key)
                if (roots.any { it in replacedLists || it in entries }) continue
                entries[canonical] = Entry(key, value, entries.size, key in source.literalKeys)
                definedLists += roots
            }
            replacedLists += definedLists
        }
    }

    private var origins: Map<String, List<String>>? = null

    /** Retain only source names, never overridden values or credentials. */
    internal fun recordOrigins(sources: List<PropertySource>) {
        val names = linkedMapOf<String, MutableList<String>>()
        for (source in sources) {
            val keys = linkedSetOf<String>()
            for (key in source.properties.keys) {
                keys += PropertyKeys.canonical(key)
                keys += PropertyKeys.listRoots(key)
            }
            for (key in keys) names.getOrPut(key) { mutableListOf() }.add(source.name)
        }
        origins = names
    }

    /** Source names in priority order for a key. Null means tracing was disabled. */
    public fun sourcesOf(key: String): List<String>? =
        origins?.let { it[PropertyKeys.canonical(key)].orEmpty().toList() }

    /** Compare property names using the same rules as configuration binding. */
    public fun matchesKey(first: String, second: String): Boolean =
        PropertyKeys.canonical(first) == PropertyKeys.canonical(second)

    internal val root: PropertyNode by lazy { PropertyNode.build(entries.values) }

    /** Returns the value with placeholders resolved, or null if the key is absent. */
    public operator fun get(key: String): String? = raw(key)?.let { resolve(it) }

    public fun getOrDefault(key: String, default: String): String = get(key) ?: default

    public fun require(key: String): String = get(key) ?: throw ConfigurationException("Missing required property '$key'")

    public fun containsKey(key: String): Boolean = raw(key) != null || node(key)?.isEmpty == false

    /** Converts a value to [type], including lists, maps, and objects. Returns null if the key is absent. */
    public fun <T : Any> get(key: String, type: KClass<T>): T? {
        @Suppress("UNCHECKED_CAST")
        return PropertyBinder(this).bindOrNull(key, node(key), type.createType()) as T?
    }

    public inline fun <reified T : Any> property(key: String): T? = getTyped(key, typeOf<T>())

    @PublishedApi
    internal fun <T> getTyped(key: String, type: KType): T? {
        @Suppress("UNCHECKED_CAST")
        return PropertyBinder(this).bindOrNull(key, node(key), type) as T?
    }

    /** Binds properties under [prefix] to the primary constructor of [type]. Uses constructor defaults when properties are absent. */
    public fun <T : Any> bind(prefix: String, type: KClass<T>): T {
        @Suppress("UNCHECKED_CAST")
        return PropertyBinder(this).bindObject(prefix, node(prefix), type) as T
    }

    public inline fun <reified T : Any> bind(prefix: String): T = bind(prefix, T::class)

    /** Returns true if any profile expression matches. `!prod` matches when `prod` is inactive. */
    public fun acceptsProfiles(vararg expressions: String): Boolean = expressions.any { expression ->
        val trimmed = expression.trim()
        if (trimmed.startsWith("!")) trimmed.substring(1).trim() !in activeProfiles else trimmed in activeProfiles
    }

    /** Expands `${key}` and `${key:default}` placeholders. */
    public fun resolvePlaceholders(text: String): String = resolvePlaceholders(text, null)

    internal fun singlePlaceholder(text: String): Pair<String, String?>? {
        val trimmed = text.trim()
        if (!trimmed.startsWith("\${") || matchingBrace(trimmed, 2) != trimmed.lastIndex) return null
        return placeholderParts(trimmed.substring(2, trimmed.lastIndex)).takeIf { it.first.isNotEmpty() }
    }

    internal fun bindPlaceholder(key: String, type: KType): Any? {
        val property = node(key)
        val envEntry = if (property?.entry == null) reference(key) else null
        val acceptsText = property == null || when (val target = type.classifier) {
            List::class, Collection::class, Iterable::class, Set::class -> property.indices.isEmpty()
            else -> target is KClass<*> && StringConverters.isSimple(target)
        }
        val source = if (envEntry != null && acceptsText) {
            PropertyNode(envEntry)
        } else property
        return PropertyBinder(this).bindOrNull(key, source, type)
    }

    internal fun node(key: String): PropertyNode? = if (key.isEmpty()) root else root.find(PropertyKeys.segments(key))

    private fun raw(key: String): Entry? = entries[PropertyKeys.canonical(key)]

    private fun reference(key: String): Entry? = raw(key) ?: environmentVariables[key]?.let { Entry(key, it, 0) }

    internal fun resolve(entry: Entry, resolving: MutableSet<String> = HashSet()): String =
        if (entry.isLiteral) entry.value else resolvePlaceholders(entry.value, entry.key, resolving)

    private fun placeholderParts(body: String): Pair<String, String?> {
        val colon = body.indexOf(':')
        return if (colon < 0) body.trim() to null else body.substring(0, colon).trim() to body.substring(colon + 1)
    }

    private fun resolvePlaceholders(text: String, owner: String?, resolving: MutableSet<String> = HashSet()): String {
        if (!text.contains("\${")) return text
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val start = text.indexOf("\${", i)
            if (start < 0) {
                out.append(text, i, text.length)
                break
            }
            out.append(text, i, start)
            val end = matchingBrace(text, start + 2)
                ?: throw ConfigurationException("Unclosed placeholder${owner?.let { " in property '$it'" } ?: ""}")
            val (key, default) = placeholderParts(text.substring(start + 2, end))

            if (!resolving.add(key)) throw ConfigurationException("Circular property reference: ${resolving.joinToString(" -> ")} -> $key")
            val entry = reference(key) ?: default?.let { Entry(key, it, 0) }
                ?: throw ConfigurationException("Unknown property '$key'${owner?.let { " (referenced by '$it')" } ?: ""}")
            out.append(resolve(entry, resolving))
            resolving.remove(key)
            i = end + 1
        }
        return out.toString()
    }

    private fun matchingBrace(text: String, from: Int): Int? {
        var depth = 1
        var i = from
        while (i < text.length) {
            when {
                text.startsWith("\${", i) -> { depth++; i += 2; continue }
                text[i] == '}' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return null
    }

    override fun toString(): String = "Environment(profiles=$activeProfiles, ${entries.size} keys)"

    public companion object {
        public fun empty(): Environment = Environment(emptyList(), emptyList(), emptyMap())

        /** Creates an environment containing only the supplied values, for use in tests. */
        public fun of(vararg properties: Pair<String, String>, profiles: List<String> = emptyList()): Environment =
            Environment(listOf(PropertySource("inline", properties.toMap())), profiles, emptyMap())
    }
}

/** A tree of key segments used for property binding. */
internal class PropertyNode(var entry: Environment.Entry? = null) {
    val names = LinkedHashMap<String, Pair<String, PropertyNode>>() // Canonical name to (original name, node).
    val indices = java.util.TreeMap<Int, PropertyNode>()

    val isEmpty: Boolean get() = entry == null && names.isEmpty() && indices.isEmpty()

    fun find(segments: List<PropertyKeys.Segment>): PropertyNode? {
        var node: PropertyNode = this
        for (segment in segments) {
            node = when (segment) {
                is PropertyKeys.Segment.Name -> node.names[segment.canonical]?.second
                is PropertyKeys.Segment.Index -> node.indices[segment.index]
            } ?: return null
        }
        return node
    }

    companion object {
        fun build(entries: Collection<Environment.Entry>): PropertyNode {
            val root = PropertyNode()
            for (entry in entries) {
                var node = root
                for (segment in PropertyKeys.segments(entry.key)) {
                    node = when (segment) {
                        is PropertyKeys.Segment.Name -> node.names.getOrPut(segment.canonical) { segment.original to PropertyNode() }.second
                        is PropertyKeys.Segment.Index -> node.indices.getOrPut(segment.index) { PropertyNode() }
                    }
                }
                // When different bracket spellings reach the same node, the first value wins.
                if (node.entry == null) node.entry = entry
            }
            return root
        }
    }
}
