package org.vaxcer.data.json

import org.vaxcer.data.JsonColumns
import org.vaxcer.data.SqlJson
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import kotlin.reflect.KProperty1

@PublishedApi
internal val defaultMapper: JsonMapper by lazy {
    JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
}

/** Registers a JSON column using the property's declared Kotlin type, including generic arguments. */
public inline fun <T : Any, reified V : Any> JsonColumns<T>.json(
    property: KProperty1<T, V?>,
    mapper: JsonMapper = defaultMapper,
) {
    val type = object : TypeReference<V>() {}
    val writer = mapper.writerFor(type)
    val reader = mapper.readerFor(type)
    json(property, writer::writeValueAsString) { text -> reader.readValue<V?>(text) }
}

public inline fun <reified V> V.toSqlJson(mapper: JsonMapper = defaultMapper): SqlJson =
    SqlJson(mapper.writerFor(object : TypeReference<V>() {}).writeValueAsString(this))

public inline fun <reified V> SqlJson.decode(mapper: JsonMapper = defaultMapper): V {
    val value: V? = mapper.readValue(text, object : TypeReference<V>() {})
    require(value is V) { "Cannot decode JSON null as a non-nullable type" }
    return value
}
