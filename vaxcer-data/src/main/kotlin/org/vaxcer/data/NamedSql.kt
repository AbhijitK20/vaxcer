package org.vaxcer.data

/** SQL with named parameters and the lexical rules of the selected database. */
internal class NamedSql(val sql: String, private val dialect: Dialect, selectMethod: String? = null) {
    private val parameters = SqlParameterScanner(sql, dialect.syntax, selectMethod).parse()
    private val names = parameters.mapTo(LinkedHashSet()) { it.name }

    sealed interface Binding {
        val isJson: Boolean

        class Value(value: Any, val expandCollections: Boolean = true) : Binding {
            override val isJson: Boolean = value is SqlJson
            val value: Any = when (value) {
                is Enum<*> -> value.name
                is SqlJson -> value.text
                else -> value
            }
        }

        class Null(type: Class<*>) : Binding {
            override val isJson: Boolean = type == SqlJson::class.java
            val type: Class<*> = if (isJson || type.isEnum) String::class.java else type
        }
    }

    class Rendered(val sql: String, val arguments: List<Binding>)

    fun requireBindings(supplied: Set<String>, source: String = sql) {
        val missing = names - supplied
        require(missing.isEmpty()) { "Unbound SQL parameters: ${missing.joinToString { ":$it" }} ($source)" }
        val unknown = supplied - names
        require(unknown.isEmpty()) { "Bindings have no matching SQL parameters: ${unknown.joinToString { ":$it" }} ($source)" }
    }

    /** Expands collection values into separate placeholders. */
    fun render(bindings: Map<String, Binding>): Rendered {
        requireBindings(bindings.keys)
        val out = StringBuilder(sql.length)
        val arguments = ArrayList<Binding>()
        val assigned = HashMap<String, String>()
        var offset = 0
        for ((name, start, end) in parameters) {
            out.append(sql, offset, start)
            val placeholders = assigned[name] ?: expand(bindings.getValue(name)).joinToString(", ") { binding ->
                appendArgument(binding, arguments)
            }
            if (dialect.reusesPlaceholders) assigned[name] = placeholders
            out.append(placeholders)
            offset = end
        }
        out.append(sql, offset, sql.length)
        return Rendered(out.toString(), arguments)
    }

    private fun appendArgument(binding: Binding, arguments: MutableList<Binding>): String {
        val marker = dialect.placeholder(arguments.size)
        arguments += binding
        // PostgreSQL and H2 receive JSON text as VARCHAR. Tell them to parse it as a document.
        return when {
            !binding.isJson -> marker
            dialect == Dialect.POSTGRESQL -> "CAST($marker AS json)"
            dialect == Dialect.H2 -> "$marker FORMAT JSON"
            else -> marker
        }
    }

    private fun expand(binding: Binding): List<Binding> {
        if (binding !is Binding.Value || !binding.expandCollections) return listOf(binding)
        val items: Collection<*> = when (val value = binding.value) {
            is Collection<*> -> value
            is Array<*> -> value.asList()
            else -> return listOf(binding)
        }
        require(items.isNotEmpty()) { "Cannot bind an empty collection because IN () is invalid SQL" }
        return items.map { Binding.Value(requireNotNull(it) { "Cannot bind a collection that contains null" }) }
    }
}
