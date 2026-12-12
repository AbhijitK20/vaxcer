package io.vaxcer.web.http

/** Case-insensitive HTTP headers. A name can have multiple values. */
public class HttpHeaders private constructor(
    private val entries: MutableMap<String, MutableList<String>>,
    private val originalNames: MutableMap<String, String>,
) {
    public constructor() : this(LinkedHashMap(), HashMap())

    public operator fun get(name: String): String? = entries[key(name)]?.firstOrNull()
    public operator fun get(header: HttpHeader): String? = get(header.fieldName)

    public fun getAll(name: String): List<String> = entries[key(name)]?.toList() ?: emptyList()
    public fun getAll(header: HttpHeader): List<String> = getAll(header.fieldName)

    public operator fun contains(name: String): Boolean = key(name) in entries
    public operator fun contains(header: HttpHeader): Boolean = contains(header.fieldName)

    /** Replaces all existing values with [value]. */
    public operator fun set(name: String, value: String) {
        entries[key(name)] = mutableListOf(value)
        originalNames[key(name)] = name
    }

    public operator fun set(header: HttpHeader, value: String): Unit = set(header.fieldName, value)

    public fun add(name: String, value: String) {
        entries.getOrPut(key(name)) { mutableListOf() }.add(value)
        originalNames.putIfAbsent(key(name), name)
    }

    public fun add(header: HttpHeader, value: String): Unit = add(header.fieldName, value)

    public fun remove(name: String) {
        entries.remove(key(name))
        originalNames.remove(key(name))
    }

    public fun remove(header: HttpHeader): Unit = remove(header.fieldName)

    public val names: Set<String> get() = entries.keys.mapTo(LinkedHashSet()) { originalNames[it] ?: it }

    public fun forEach(action: (name: String, value: String) -> Unit) {
        for ((k, values) in entries) {
            val name = originalNames[k] ?: k
            values.forEach { action(name, it) }
        }
    }

    public fun copy(): HttpHeaders = HttpHeaders(
        entries.mapValuesTo(LinkedHashMap()) { it.value.toMutableList() },
        HashMap(originalNames),
    )

    override fun toString(): String = entries.toString()

    private fun key(name: String) = name.lowercase()

    public companion object {
        public const val CONTENT_TYPE: String = "Content-Type"
        public const val CONTENT_LENGTH: String = "Content-Length"
        public const val ACCEPT: String = "Accept"
        public const val ALLOW: String = "Allow"
        public const val LOCATION: String = "Location"

        public fun of(vararg pairs: Pair<String, String>): HttpHeaders =
            HttpHeaders().apply { pairs.forEach { (k, v) -> add(k, v) } }
    }
}

/** Adds a field to Vary unless an existing line already covers it. */
internal fun HttpHeaders.varyBy(name: String) {
    val covered = getAll(HttpHeader.VARY).any { line ->
        line.split(',').any { token ->
            val field = token.trim()
            field == "*" || field.equals(name, ignoreCase = true)
        }
    }
    if (!covered) add(HttpHeader.VARY, name)
}
