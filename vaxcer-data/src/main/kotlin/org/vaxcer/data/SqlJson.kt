package org.vaxcer.data

import kotlin.reflect.KProperty1

/** A serialized JSON document. Use Kotlin null for SQL NULL and SqlJson("null") for JSON null. */
public data class SqlJson(val text: String)

/** Configures JSON serialization for individual constructor properties of a mapped entity. */
public class JsonColumns<T : Any> @PublishedApi internal constructor() {
    internal class Codec(val encode: (Any) -> String, val decode: (String) -> Any?)

    internal val codecs = mutableMapOf<KProperty1<T, *>, Codec>()

    public fun <V : Any> json(property: KProperty1<T, V?>, encode: (V) -> String, decode: (String) -> V?) {
        require(property !in codecs) { "A JSON codec is already registered for ${property.name}" }
        @Suppress("UNCHECKED_CAST")
        codecs[property] = Codec({ encode(it as V) }, decode)
    }
}
