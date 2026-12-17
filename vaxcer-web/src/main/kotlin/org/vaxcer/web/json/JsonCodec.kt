package org.vaxcer.web.json

import org.vaxcer.web.error.BindingException
import org.vaxcer.web.http.baseType
import tools.jackson.core.JacksonException
import tools.jackson.databind.JavaType
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.lang.reflect.Type
import java.util.concurrent.ConcurrentHashMap

/** Encodes and decodes JSON request and response bodies. Register a [JsonCodec] Vaxel to replace the default Jackson codec. */
public interface JsonCodec {
    /** Throws [BindingException] for malformed input. */
    public fun read(bytes: ByteArray, type: Type): Any?

    public fun write(value: Any?): ByteArray

    public companion object {
        public const val CONTENT_TYPE: String = "application/json"

        public fun isJson(contentType: String?): Boolean {
            if (contentType == null) return false
            val mime = baseType(contentType)
            return mime == "application/json" || mime.endsWith("+json")
        }
    }
}

public class JacksonJsonCodec(private val mapper: JsonMapper) : JsonCodec {
    private val types = ConcurrentHashMap<Type, JavaType>()

    override fun read(bytes: ByteArray, type: Type): Any? {
        val javaType = types.computeIfAbsent(type) { mapper.typeFactory.constructType(it) }
        return mapper.readBody(bytes, javaType, "JSON")
    }

    override fun write(value: Any?): ByteArray = mapper.writeValueAsBytes(value)
}

/** Reports malformed input as a [BindingException] that names the failing property. */
internal fun ObjectMapper.readBody(bytes: ByteArray, type: JavaType, format: String): Any? =
    try {
        readValue(bytes, type)
    } catch (e: JacksonException) {
        val path = e.path.joinToString(".") { it.propertyName ?: "[${it.index}]" }.replace(".[", "[")
        val reason = if (path.isEmpty()) "Invalid $format in request body" else "Missing or invalid value at '$path' in request body"
        throw BindingException(reason, e)
    }

/** Default JsonMapper with the Kotlin module. Jackson 3 includes java.time support. */
public fun defaultJsonMapper(): JsonMapper =
    JsonMapper.builder()
        .addModule(KotlinModule.Builder().build())
        .build()
