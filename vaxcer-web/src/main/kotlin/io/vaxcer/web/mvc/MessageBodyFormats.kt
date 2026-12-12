package io.vaxcer.web.mvc

import io.vaxcer.web.http.MediaType
import io.vaxcer.web.json.readBody
import tools.jackson.databind.ObjectMapper
import tools.jackson.dataformat.cbor.CBORMapper
import tools.jackson.dataformat.smile.SmileMapper
import tools.jackson.dataformat.xml.XmlMapper
import tools.jackson.dataformat.yaml.YAMLMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.temporal.Temporal
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.KType
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.jvm.javaType

/**
 * Encodes handler return values in a media type other than JSON. Register an implementation as a Vaxel.
 * Registered writers take precedence over the built-in ones. JSON always uses [io.vaxcer.web.json.JsonCodec].
 *
 * `String`, `ByteArray`, `Path`, and `File` values are sent without conversion and never reach a writer.
 */
public interface MessageBodyWriter {
    /** Media types without parameters. `application/xml` also matches types with the `+xml` suffix, such as `application/atom+xml`. */
    public val mediaTypes: List<String>

    /** Returns whether this writer can encode the declared [type]. Runs at startup for handlers with `@Produces`. */
    public fun supports(type: KType): Boolean = true

    /** Encodes [value]. [type] is the declared body type, including type arguments. Write text as UTF-8. */
    public fun write(value: Any, type: KType, contentType: String): ByteArray
}

/**
 * Decodes request bodies in a media type other than JSON. Register an implementation as a Vaxel.
 * A reader applies only to handlers that list its media type in `@Consumes`. Registered readers take precedence over the built-in ones.
 */
public interface MessageBodyReader {
    /** Media types, matched by the rules in [MessageBodyWriter.mediaTypes]. */
    public val mediaTypes: List<String>

    /** Returns whether this reader can decode the declared parameter [type]. Runs at startup. */
    public fun supports(type: KType): Boolean = true

    /** Throws [io.vaxcer.web.error.BindingException] for malformed input. */
    public fun read(bytes: ByteArray, type: KType, contentType: String): Any?
}

internal fun baseType(contentType: String): String = contentType.substringBefore(';').trim().lowercase()

/** Returns whether a list of supported media types covers [contentType], directly or through its structured suffix. */
internal fun List<String>.cover(contentType: String): Boolean {
    val type = baseType(contentType)
    val suffix = type.substringAfterLast('+', "")
    return type in this || (suffix.isNotEmpty() && "application/$suffix" in this)
}

/**
 * Reads and writes any format that has a Jackson mapper. Register one to add a format or to replace the mapper of a built-in format.
 * Declare the Vaxel with this type, so that it applies to both requests and responses.
 */
public class JacksonBodyCodec internal constructor(
    override val mediaTypes: List<String>,
    mapper: () -> ObjectMapper,
) : MessageBodyWriter, MessageBodyReader {
    public constructor(mapper: ObjectMapper, vararg mediaTypes: String) : this(mediaTypes.toList(), { mapper })

    private val mapper by lazy(mapper)

    override fun supports(type: KType): Boolean = true

    override fun write(value: Any, type: KType, contentType: String): ByteArray {
        val declared = mapper.constructType(type.javaType)
        // The declared type of a container gives XML a stable root name. Other values keep the properties of their runtime class.
        return if (declared.isContainerType) mapper.writerFor(declared).writeValueAsBytes(value) else mapper.writeValueAsBytes(value)
    }

    override fun read(bytes: ByteArray, type: KType, contentType: String): Any? =
        mapper.readBody(bytes, mapper.constructType(type.javaType), baseType(contentType))
}

/** Writes a scalar with `toString()`. Other objects have no defined text form. */
internal object TextBodyWriter : MessageBodyWriter {
    private val scalars = listOf(
        CharSequence::class, Number::class, Boolean::class, Char::class, Enum::class, UUID::class, Temporal::class,
    )

    override val mediaTypes: List<String> = listOf(MediaType.TEXT_PLAIN)

    override fun supports(type: KType): Boolean {
        val declared = type.classifier as? KClass<*> ?: return false
        return scalars.any { declared.isSubclassOf(it) }
    }

    override fun write(value: Any, type: KType, contentType: String): ByteArray = value.toString().toByteArray(Charsets.UTF_8)
}

/** A built-in format becomes available when its optional Jackson module is on the classpath. */
internal object BuiltinBodyFormats {
    private class Format(val module: String, val mapperClass: String, val mediaTypes: List<String>, val create: (List<String>) -> MessageBodyWriter)

    // Each mapper is referenced only inside its lambda, so a missing module does not stop this class from loading.
    private val formats = listOf(
        Format("xml", "tools.jackson.dataformat.xml.XmlMapper", listOf(MediaType.APPLICATION_XML, MediaType.TEXT_XML)) { types ->
            JacksonBodyCodec(types) { XmlMapper.builder().addModule(kotlinModule()).build() }
        },
        Format("yaml", "tools.jackson.dataformat.yaml.YAMLMapper", listOf(MediaType.APPLICATION_YAML, "application/x-yaml", "text/yaml")) { types ->
            JacksonBodyCodec(types) { YAMLMapper.builder().addModule(kotlinModule()).build() }
        },
        Format("csv", "tools.jackson.dataformat.csv.CsvMapper", listOf(MediaType.TEXT_CSV)) { CsvBodyWriter() },
        Format("cbor", "tools.jackson.dataformat.cbor.CBORMapper", listOf(MediaType.APPLICATION_CBOR)) { types ->
            JacksonBodyCodec(types) { CBORMapper.builder().addModule(kotlinModule()).build() }
        },
        Format("smile", "tools.jackson.dataformat.smile.SmileMapper", listOf(MediaType.APPLICATION_SMILE)) { types ->
            JacksonBodyCodec(types) { SmileMapper.builder().addModule(kotlinModule()).build() }
        },
    )

    val writers: List<MessageBodyWriter> = listOf(TextBodyWriter) + formats.filter { isPresent(it.mapperClass) }.map { it.create(it.mediaTypes) }

    val readers: List<MessageBodyReader> = writers.filterIsInstance<MessageBodyReader>()

    /** Names the dependency that enables [contentType], or returns null if no built-in format covers it. */
    fun missingModule(contentType: String): String? {
        val type = baseType(contentType)
        return formats.firstOrNull { type in it.mediaTypes && !isPresent(it.mapperClass) }
            ?.let { "tools.jackson.dataformat:jackson-dataformat-${it.module}" }
    }

    private fun isPresent(className: String): Boolean =
        runCatching { Class.forName(className, false, BuiltinBodyFormats::class.java.classLoader) }.isSuccess
}

internal fun kotlinModule() = KotlinModule.Builder().build()
