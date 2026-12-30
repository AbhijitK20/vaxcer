package org.vaxcer.core.env

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecodingException
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.exceptions.DuplicateKeyException
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.exceptions.ReaderException
import org.tomlj.Toml
import org.tomlj.TomlArray
import org.tomlj.TomlTable
import org.w3c.dom.CharacterData
import org.w3c.dom.Comment
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import java.io.CharConversionException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.util.Collections
import java.util.IdentityHashMap
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

internal data class EnvBinding(val key: String, val name: String, val literal: Boolean, val ignoreBlank: Boolean)
internal data class ConfigFile(val source: PropertySource, val bindings: Map<String, EnvBinding>)

/**
 * Parses TOML, YAML, JSON, and XML configuration files into flat [PropertySource] entries and `vaxcer.env` bindings.
 * Parser diagnostics omit configuration values and untrusted parser causes.
 */
internal object ConfigurationParser {
    private const val ENV_BINDINGS = "vaxcer.env"
    private const val MAX_FLATTENED_NODES = 10_000
    private const val MAX_NESTING_DEPTH = 256
    private val BINDING_OPTIONS = setOf("name", "literal", "ignore-blank")
    private val BOOLEAN_BINDING_OPTIONS = setOf("literal", "ignore-blank")
    private val JSON_NUMBER = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

    private class ConfigParseException(message: String) : RuntimeException(message, null, false, false)

    fun parse(name: String, extension: String, input: InputStream): ConfigFile = try {
        val [properties, bindings] = when (extension) {
            "toml" -> parseToml(input)
            "yaml", "yml" -> parseYaml(name, input)
            "json" -> parseJson(input)
            "xml" -> parseXml(input)
            else -> fail("Unsupported configuration extension '$extension'")
        }
        ConfigFile(PropertySource(name, properties), bindings)
    } catch (e: ConfigParseException) {
        throw ConfigurationException("Cannot read configuration file '$name': ${e.message}")
    } catch (_: IOException) {
        throw ConfigurationException("Cannot read configuration file '$name': I/O error")
    }

    // ---------- TOML ----------

    private fun parseToml(input: InputStream): Pair<Map<String, String>, Map<String, EnvBinding>> {
        val document = Toml.parse(decodeUtf8(input))
        checkSyntax(!document.hasErrors()) { document.errors().joinToString("\n") }
        val properties = LinkedHashMap<String, String>()
        flattenToml("", document, properties)
        val bindings = parseBindingsMap(document.get(ENV_BINDINGS)?.let(::tomlToMap))
        return properties to bindings
    }

    private fun tomlToMap(value: Any?): Any? = when (value) {
        is TomlTable -> value.entrySet().associate { [k, v] -> k to tomlToMap(v) }
        else -> value
    }

    private fun flattenToml(prefix: String, value: Any, into: MutableMap<String, String>) {
        if (prefix == ENV_BINDINGS) return
        when (value) {
            is TomlTable -> for ([key, item] in value.entrySet()) {
                val seg = segment(key) { value.inputPositionOf(listOf(key)).toString() }
                flattenToml(childPath(prefix, seg), item, into)
            }
            is TomlArray -> flattenList(prefix, value.size(), into) { index, itemPath ->
                flattenToml(itemPath, value[index], into)
            }
            else -> into[prefix] = value.toString()
        }
    }

    // ---------- YAML ----------

    private fun parseYaml(name: String, input: InputStream): Pair<Map<String, String>, Map<String, EnvBinding>> {
        val text = decodeUtf8(input)
        val document = try {
            Load(LoadSettings.builder().setLabel(name).setAllowDuplicateKeys(false).build()).loadFromString(text)
        } catch (e: Exception) {
            fail(yamlError(text, e))
        }
        if (document == null) return emptyMap<String, String>() to emptyMap()
        checkSyntax(document is Map<*, *>) { "Expected a YAML mapping at the root" }
        return flattenDocument(document)
    }

    private fun yamlError(text: String, error: Exception): String = when (error) {
        is MarkedYamlEngineException -> {
            val kind = if (error is DuplicateKeyException) "Duplicate YAML key" else "Invalid YAML syntax"
            val mark = error.problemMark.orElse(null) ?: error.contextMark.orElse(null)
            mark?.let { "$kind at line ${it.line + 1}, column ${it.column + 1}" } ?: kind
        }
        is ReaderException ->
            if (error.position >= 0) "Invalid YAML syntax at ${lineAndColumnFromCodePoint(text, error.position)}"
            else "Invalid YAML syntax"
        else -> "Invalid YAML syntax"
    }

    // ---------- JSON ----------

    private fun parseJson(input: InputStream): Pair<Map<String, String>, Map<String, EnvBinding>> {
        val text = decodeUtf8(input)
        val root = try {
            JsonReader(text).read()
        } catch (e: JsonSyntaxException) {
            fail(if (e.offset >= 0) "${e.kind} at ${lineAndColumn(text, e.offset)}" else e.kind)
        }
        checkSyntax(root is Map<*, *>) { "Expected a JSON object at the root" }
        return flattenDocument(root)
    }

    private class JsonNumber(private val raw: String) {
        override fun toString(): String = raw
    }

    private class JsonSyntaxException(val offset: Int, val kind: String = "Invalid JSON syntax") :
        RuntimeException(null, null, false, false)

    /** Single-pass RFC 8259 reader that rejects unquoted tokens and duplicate object keys. */
    private class JsonReader(private val input: String) {
        private var index = 0

        fun read(): Any? {
            val root = readValue(0)
            if (next() != null) syntaxError()
            return root
        }

        private fun readValue(depth: Int): Any? = when (next() ?: syntaxError()) {
            '"' -> readString()
            '{' -> {
                if (depth >= MAX_NESTING_DEPTH) syntaxError()
                val keys = HashSet<String>()
                buildMap {
                    forEachDelimited('}') {
                        val keyStart = nextOffset()
                        if (keyStart < 0 || input[keyStart] != '"') syntaxError()
                        val key = readString()
                        if (!keys.add(key)) syntaxError(keyStart, "Duplicate JSON key")
                        if (next() != ':') syntaxError()
                        index++
                        put(key, readValue(depth + 1))
                    }
                }
            }
            '[' -> {
                if (depth >= MAX_NESTING_DEPTH) syntaxError()
                buildList { forEachDelimited(']') { add(readValue(depth + 1)) } }
            }
            else -> readLiteral()
        }

        private inline fun forEachDelimited(close: Char, element: () -> Unit) {
            index++ // Consume opening '{' or '['.
            if (next() == close) {
                index++
                return
            }
            while (true) {
                element()
                when (next()) {
                    ',' -> {
                        index++
                        if (next() == close) syntaxError()
                    }
                    close -> {
                        index++
                        return
                    }
                    else -> syntaxError()
                }
            }
        }

        private fun readLiteral(): Any? {
            val start = index
            while (index < input.length && input[index] !in " \t\r\n,]}") index++
            return when (val literal = input.substring(start, index)) {
                "null" -> null
                "true" -> true
                "false" -> false
                else -> if (JSON_NUMBER.matches(literal)) JsonNumber(literal) else syntaxError(start)
            }
        }

        @OptIn(ExperimentalSerializationApi::class)
        private fun readString(): String {
            val start = index
            index++
            var escaped = false
            while (index < input.length) {
                when (input[index++]) {
                    '"' -> {
                        if (!escaped) return input.substring(start + 1, index - 1)
                        return try {
                            Json.decodeFromString<String>(input.substring(start, index))
                        } catch (e: JsonDecodingException) {
                            syntaxError(if (e.offset >= 0) start + e.offset else start)
                        } catch (_: SerializationException) {
                            syntaxError(start)
                        }
                    }
                    '\\' -> {
                        if (index >= input.length) syntaxError(index - 1)
                        escaped = true
                        index++
                    }
                    in '\u0000'..'\u001f' -> syntaxError(index - 1)
                }
            }
            syntaxError(input.length)
        }

        private fun next(): Char? = nextOffset().let { if (it >= 0) input[it] else null }

        private fun nextOffset(): Int {
            while (index < input.length && input[index] in " \n\r\t") index++
            return if (index < input.length) index else -1
        }

        private fun syntaxError(at: Int = index, kind: String = "Invalid JSON syntax"): Nothing =
            throw JsonSyntaxException(at, kind)
    }

    // ---------- Map/list document flattening (YAML & JSON) ----------

    private class FlattenState {
        val ancestors: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
        var visits: Int = 0
    }

    private fun flattenDocument(root: Map<*, *>): Pair<Map<String, String>, Map<String, EnvBinding>> {
        val properties = LinkedHashMap<String, String>()
        flattenMap("", root, properties, FlattenState())
        val bindings = (root["vaxcer"] as? Map<*, *>)?.let { parseBindingsMap(it["env"]) }.orEmpty()
        return properties to bindings
    }

    private fun flattenMap(
        prefix: String,
        value: Any?,
        into: MutableMap<String, String>,
        state: FlattenState,
        depth: Int = 0,
    ) {
        if (prefix == ENV_BINDINGS) return
        checkSyntax(++state.visits <= MAX_FLATTENED_NODES) {
            "Configuration exceeds the maximum of $MAX_FLATTENED_NODES flattened nodes"
        }
        when (value) {
            null -> Unit
            is Map<*, *> -> {
                checkSyntax(depth < MAX_NESTING_DEPTH) { "Configuration exceeds the maximum nesting depth of $MAX_NESTING_DEPTH" }
                withAncestor(prefix, value, state) {
                    val seenKeys = HashSet<String>(value.size)
                    for ([rawKey, item] in value) {
                        checkSyntax(rawKey != null) { "Configuration map key cannot be null" }
                        val key = rawKey.toString()
                        checkSyntax(seenKeys.add(key)) { "Duplicate configuration key" }
                        flattenMap(childPath(prefix, segment(key)), item, into, state, depth + 1)
                    }
                }
            }
            is List<*> -> {
                checkSyntax(depth < MAX_NESTING_DEPTH) { "Configuration exceeds the maximum nesting depth of $MAX_NESTING_DEPTH" }
                withAncestor(prefix, value, state) {
                    flattenList(prefix, value.size, into) { index, itemPath ->
                        val item = value[index]
                        checkSyntax(item != null) { "List item '$itemPath' cannot be null" }
                        flattenMap(itemPath, item, into, state, depth + 1)
                    }
                }
            }
            else -> if (prefix.isNotEmpty()) into[prefix] = value.toString()
        }
    }

    private inline fun withAncestor(prefix: String, node: Any, state: FlattenState, block: () -> Unit) {
        checkSyntax(state.ancestors.add(node)) { "Circular reference at '$prefix'" }
        try {
            block()
        } finally {
            state.ancestors.remove(node)
        }
    }

    // ---------- XML ----------

    private fun parseXml(input: InputStream): Pair<Map<String, String>, Map<String, EnvBinding>> {
        val root = try {
            xmlDocumentBuilder().parse(input).documentElement
        } catch (e: SAXParseException) {
            val location = if (e.lineNumber > 0 && e.columnNumber > 0) " at line ${e.lineNumber}, column ${e.columnNumber}" else ""
            fail("Invalid XML syntax$location")
        } catch (_: SAXException) {
            fail("Invalid XML syntax")
        } catch (_: CharConversionException) {
            fail("Invalid UTF-8")
        }
        val properties = LinkedHashMap<String, String>()
        val bindings = LinkedHashMap<String, EnvBinding>()
        flattenXml("", root, properties, bindings, isRoot = true)
        return properties to bindings
    }

    private fun xmlDocumentBuilder(): DocumentBuilder =
        DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            isXIncludeAware = false
            isExpandEntityReferences = false
        }.newDocumentBuilder().apply { setErrorHandler(SilentSaxErrorHandler) }

    private fun flattenXml(
        prefix: String,
        element: Element,
        into: MutableMap<String, String>,
        bindings: MutableMap<String, EnvBinding>,
        isRoot: Boolean = false,
        depth: Int = 0,
    ) {
        checkSyntax(depth <= MAX_NESTING_DEPTH) {
            "Configuration exceeds the maximum nesting depth of $MAX_NESTING_DEPTH"
        }
        val [children, directText] = childElementsAndText(element)
        if (prefix == ENV_BINDINGS) {
            checkSyntax(directText.isBlank()) { "Element '${element.tagName}' under $ENV_BINDINGS cannot contain text" }
            bindings.putAll(parseXmlBindings(children))
            return
        }
        if (children.isEmpty()) {
            checkSyntax(!isRoot || directText.isBlank()) { "Expected child elements under root element '${element.tagName}'" }
            if (!isRoot) into[prefix] = directText
            return
        }
        checkSyntax(directText.isBlank()) { "Element '${element.tagName}' cannot mix text and child elements" }
        val grouped = LinkedHashMap<String, MutableList<Element>>()
        for (child in children) {
            val rawKey = if (child.tagName == "entry" && child.hasAttribute("key")) child.getAttribute("key") else child.tagName
            grouped.getOrPut(segment(rawKey)) { ArrayList() }.add(child)
        }
        for ([seg, items] in grouped) {
            val path = childPath(prefix, seg)
            if (items.size > 1 || items.any { it.getAttribute("list") == "true" }) {
                items.forEachIndexed { index, child -> flattenXml("$path[$index]", child, into, bindings, depth = depth + 1) }
            } else {
                flattenXml(path, items[0], into, bindings, depth = depth + 1)
            }
        }
    }

    private fun parseXmlBindings(children: List<Element>): Map<String, EnvBinding> {
        val raw = LinkedHashMap<String, Any?>()
        val seen = HashSet<String>()
        for (child in children) {
            val key = if (child.hasAttribute("key")) child.getAttribute("key") else child.tagName
            checkSyntax(seen.add(PropertyKeys.canonical(key))) { "Duplicate environment binding for property '$key'" }
            val [subElements, directText] = childElementsAndText(child)
            val opts = LinkedHashMap<String, Any?>()
            val attrs = child.attributes
            for (i in 0 until attrs.length) {
                val attr = attrs.item(i)
                if (attr.nodeName != "key") opts[attr.nodeName] = xmlOptionValue(attr.nodeName, attr.nodeValue)
            }
            for (sub in subElements) {
                val [grandChildren, subText] = childElementsAndText(sub)
                checkSyntax(grandChildren.isEmpty()) {
                    "Option '${sub.tagName}' for property '$key' under $ENV_BINDINGS must be a scalar"
                }
                checkSyntax(opts.put(sub.tagName, xmlOptionValue(sub.tagName, subText)) == null) {
                    "Duplicate option '${sub.tagName}' for property '$key' under $ENV_BINDINGS"
                }
            }
            if (subElements.isNotEmpty()) {
                checkSyntax(directText.isBlank()) { "Element '${child.tagName}' cannot mix text and child elements" }
            }
            raw[key] = if (opts.isEmpty() && subElements.isEmpty() && directText.isNotBlank()) directText else opts
        }
        return parseBindingsMap(raw)
    }

    private fun childElementsAndText(element: Element): Pair<List<Element>, String> {
        val children = ArrayList<Element>()
        val text = StringBuilder()
        val nodes = element.childNodes
        for (i in 0 until nodes.length) {
            when (val node = nodes.item(i)) {
                is Element -> children += node
                is CharacterData -> if (node !is Comment) text.append(node.data)
            }
        }
        return children to text.toString()
    }

    private fun xmlOptionValue(option: String, text: String): Any =
        if (option in BOOLEAN_BINDING_OPTIONS) text.toBooleanStrictOrNull() ?: text else text

    private object SilentSaxErrorHandler : ErrorHandler {
        override fun warning(exception: SAXParseException) = Unit
        override fun error(exception: SAXParseException) = throw exception
        override fun fatalError(exception: SAXParseException) = throw exception
    }

    // ---------- Shared validation & helpers ----------

    private inline fun flattenList(
        prefix: String,
        size: Int,
        into: MutableMap<String, String>,
        flattenItem: (index: Int, itemPath: String) -> Unit,
    ) {
        if (size == 0) {
            into[prefix] = ""
            return
        }
        for (index in 0 until size) {
            val itemPath = "$prefix[$index]"
            val sizeBefore = into.size
            flattenItem(index, itemPath)
            checkSyntax(into.size > sizeBefore) { "List item '$itemPath' must define at least one non-null property" }
        }
    }

    private fun parseBindingsMap(raw: Any?): Map<String, EnvBinding> {
        if (raw == null) return emptyMap()
        checkSyntax(raw is Map<*, *>) { "Expected a binding table under $ENV_BINDINGS" }
        return buildMap {
            for ([rawKey, options] in raw) {
                val key = rawKey?.toString().orEmpty()
                checkSyntax(rawKey != null && key.isNotBlank() && options is Map<*, *>) {
                    "Expected a binding table for property '$key' under $ENV_BINDINGS"
                }
                val optionKeys = LinkedHashSet<String>(options.size)
                for (optionKey in options.keys) {
                    checkSyntax(optionKey != null) { "Environment binding option name for property '$key' cannot be null" }
                    optionKeys += optionKey.toString()
                }
                val unknown = optionKeys - BINDING_OPTIONS
                checkSyntax(unknown.isEmpty()) {
                    "Unknown environment binding options for property '$key': ${unknown.joinToString()}"
                }
                val name = options["name"]
                checkSyntax(name is String && name.isNotBlank()) {
                    "Environment binding for property '$key' requires a variable name"
                }
                val literal = booleanOption(key, "literal", options["literal"])
                val ignoreBlank = booleanOption(key, "ignore-blank", options["ignore-blank"])
                val binding = EnvBinding(key, name, literal, ignoreBlank)
                checkSyntax(put(PropertyKeys.canonical(key), binding) == null) {
                    "Duplicate environment binding for property '$key'"
                }
            }
        }
    }

    private fun booleanOption(property: String, option: String, value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        else -> fail("Option '$option' for property '$property' under $ENV_BINDINGS must be a boolean")
    }

    private fun childPath(prefix: String, segment: String): String =
        if (prefix.isEmpty()) segment else "$prefix.$segment"

    /** Preserve configuration keys containing path separators as single map keys. */
    private fun segment(key: String, position: (() -> String)? = null): String =
        if (key.isEmpty() || '.' in key || '[' in key) {
            checkSyntax(']' !in key) {
                val where = position?.invoke()?.let { " ($it)" }.orEmpty()
                "Configuration key '$key' cannot be represented as one configuration path segment$where"
            }
            "[$key]"
        } else key

    private fun decodeUtf8(input: InputStream): String = try {
        input.readBytes().decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        fail("Invalid UTF-8")
    }

    private fun lineAndColumn(text: String, offset: Int): String {
        val end = offset.coerceIn(0, text.length)
        var line = 1
        var column = 1
        var i = 0
        while (i < end) {
            when (text[i]) {
                '\n' -> {
                    line++
                    column = 1
                }
                '\r' -> {
                    if (i + 1 < text.length && text[i + 1] == '\n') i++
                    line++
                    column = 1
                }
                else -> column++
            }
            i++
        }
        return "line $line, column $column"
    }

    private fun lineAndColumnFromCodePoint(text: String, codePointOffset: Int): String {
        val safeCodePoints = codePointOffset.coerceIn(0, text.codePointCount(0, text.length))
        return lineAndColumn(text, text.offsetByCodePoints(0, safeCodePoints))
    }

    private fun fail(message: String): Nothing = throw ConfigParseException(message)

    @OptIn(ExperimentalContracts::class)
    private inline fun checkSyntax(condition: Boolean, message: () -> String) {
        contract { returns() implies condition }
        if (!condition) fail(message())
    }
}
