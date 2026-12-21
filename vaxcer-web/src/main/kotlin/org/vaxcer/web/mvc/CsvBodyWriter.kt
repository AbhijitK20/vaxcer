package org.vaxcer.web.mvc

import org.vaxcer.web.http.MediaType
import org.vaxcer.web.http.MediaTypes
import tools.jackson.databind.BeanProperty
import tools.jackson.databind.JavaType
import tools.jackson.databind.JsonNode
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.jsonFormatVisitors.JsonArrayFormatVisitor
import tools.jackson.databind.jsonFormatVisitors.JsonFormatVisitable
import tools.jackson.databind.jsonFormatVisitors.JsonFormatVisitorWrapper
import tools.jackson.databind.jsonFormatVisitors.JsonMapFormatVisitor
import tools.jackson.databind.jsonFormatVisitors.JsonObjectFormatVisitor
import tools.jackson.databind.node.ObjectNode
import tools.jackson.dataformat.csv.CsvMapper
import tools.jackson.dataformat.csv.CsvSchema
import java.io.ByteArrayOutputStream
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KType
import kotlin.reflect.jvm.javaType

/**
 * Writes an object or a collection of objects as CSV rows below a header line.
 * Uses the charset in `Content-Type` or UTF-8 if the header omits the charset.
 * The columns come from the declared type. A nested object becomes columns such as `address.city`,
 * and a list of plain values becomes one cell separated by semicolons.
 *
 * Set [escapeFormulas] if people open the output in a spreadsheet application. Text that starts with `=`, `+`, `-`, `@`, a tab,
 * or a carriage return then gets a leading apostrophe, so it cannot run as a formula. This changes the value for other programs.
 * Register `CsvBodyWriter(escapeFormulas = true)` as a Vaxel to replace the built-in writer. It requires `jackson-dataformat-csv`.
 */
public class CsvBodyWriter(private val escapeFormulas: Boolean = false) : MessageBodyWriter {
    private val mapper by lazy {
        CsvMapper.builder().addModule(kotlinModule()).disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY).build()
    }
    private val schemas = ConcurrentHashMap<JavaType, Optional<CsvSchema>>()

    override val mediaTypes: List<String> = listOf(MediaType.TEXT_CSV)

    override fun supports(type: KType): Boolean = schema(type) != null

    override fun write(value: Any, type: KType, contentType: String): ByteArray {
        val schema = checkNotNull(schema(type)) { "Cannot write $type as CSV. $SUPPORTED_ROWS" }
        val charset = MediaTypes.charset(contentType)
        val tree = mapper.valueToTree<JsonNode>(value)
        val rows = (if (tree.isArray) tree.toList() else listOf(tree)).map { row ->
            mapper.createObjectNode().also { flatten(row, "", it, schema) }
        }
        val writer = mapper.writer(schema)
        if (charset == Charsets.UTF_8) return writer.writeValueAsBytes(rows)

        val output = ByteArrayOutputStream()
        output.writer(charset).use { writer.writeValue(it, rows) }
        return output.toByteArray()
    }

    private fun flatten(node: JsonNode, name: String, row: ObjectNode, schema: CsvSchema) {
        when {
            node.isObject -> for ((key, child) in node.properties()) flatten(child, if (name.isEmpty()) key else "$name.$key", row, schema)
            // A null nested object has no column of its own. Its columns stay empty.
            node.isNull -> if (schema.column(name) != null) row.putNull(name)
            node.isArray -> row.put(name, escape(node.joinToString(";") { if (it.isNull) "" else it.asString() }))
            node.isString -> row.put(name, escape(node.stringValue()))
            else -> row.set(name, node)
        }
    }

    private fun escape(text: String) = if (escapeFormulas && text.isNotEmpty() && text[0] in "=+-@\t\r") "'$text" else text

    private fun schema(type: KType): CsvSchema? {
        val declared = mapper.constructType(type.javaType)
        val row = if (declared.isCollectionLikeType || declared.isArrayType) declared.contentType else declared
        return schemas.computeIfAbsent(row) {
            val names = if (shape(row).properties.isEmpty()) null else columns(row, "", emptySet())
            Optional.ofNullable(names?.fold(CsvSchema.builder()) { schema, name -> schema.addColumn(name) }?.build()?.withHeader())
        }.orElse(null)
    }

    /** Returns the column names of [type], or null if its properties do not have a fixed set of plain values. */
    private fun columns(type: JavaType, name: String, parents: Set<JavaType>): List<String>? {
        val shape = shape(type)
        val item = shape.item
        return when {
            shape.isMap || type in parents -> null
            item != null -> if (shape(item).isPlain) listOf(name) else null
            shape.isObject -> shape.properties.flatMap { property ->
                columns(property.type, if (name.isEmpty()) property.name else "$name.${property.name}", parents + type) ?: return null
            }
            else -> listOf(name)
        }
    }

    private fun shape(type: JavaType): Shape = Shape().also { mapper.acceptJsonFormatVisitor(type, it) }

    /** Reads the structure that Jackson writes for a type, so annotations such as `@JsonProperty` and `@JsonIgnore` apply. */
    private class Shape : JsonFormatVisitorWrapper.Base() {
        val properties = mutableListOf<BeanProperty>()
        var isObject = false
        var isMap = false
        var isArray = false
        var item: JavaType? = null
        val isPlain get() = !isObject && !isMap && !isArray

        override fun expectObjectFormat(type: JavaType): JsonObjectFormatVisitor {
            isObject = true
            return object : JsonObjectFormatVisitor.Base(context) {
                override fun property(property: BeanProperty) { properties += property }
                override fun optionalProperty(property: BeanProperty) { properties += property }
            }
        }

        override fun expectMapFormat(type: JavaType): JsonMapFormatVisitor? {
            isMap = true
            return null
        }

        override fun expectArrayFormat(type: JavaType): JsonArrayFormatVisitor {
            isArray = true
            return object : JsonArrayFormatVisitor.Base(context) {
                override fun itemsFormat(handler: JsonFormatVisitable, elementType: JavaType) { item = elementType }
            }
        }
    }

    internal companion object {
        const val SUPPORTED_ROWS = "A CSV row can contain plain values, lists of plain values, and nested objects made of them"
    }
}
