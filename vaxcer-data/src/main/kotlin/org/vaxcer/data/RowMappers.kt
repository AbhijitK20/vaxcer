package org.vaxcer.data

import kotlin.reflect.KClass
import kotlin.reflect.KParameter
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/** Maps a result row to an object. */
public fun interface RowMapper<T : Any> {
    public fun map(row: Row): T
}

internal object RowMappers {
    private val SIMPLE: Set<KClass<*>> = setOf(
        String::class, Int::class, Long::class, Short::class, Byte::class, Double::class, Float::class, Boolean::class,
        java.math.BigDecimal::class, java.math.BigInteger::class, java.util.UUID::class, ByteArray::class,
        java.time.LocalDate::class, java.time.LocalDateTime::class, java.time.LocalTime::class,
        java.time.Instant::class, java.time.OffsetDateTime::class, java.time.ZonedDateTime::class, SqlJson::class,
    )

    private val cache = java.util.concurrent.ConcurrentHashMap<KClass<*>, RowMapper<*>>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> forType(type: KClass<T>): RowMapper<T> = cache.computeIfAbsent(type) { create(it) } as RowMapper<T>

    fun <T : Any> create(type: KClass<T>, json: Map<String, JsonColumns.Codec> = emptyMap()): RowMapper<T> {
        if (type in SIMPLE || type.java.isEnum) {
            return RowMapper { row -> row.getOrNull(0, type) ?: throw IllegalStateException("The first column is NULL") }
        }
        val constructor = type.primaryConstructor
            ?: throw IllegalArgumentException("Cannot map a row to ${type.simpleName} without a primary constructor. Supply a mapper with map { }")
        constructor.isAccessible = true
        val targets = constructor.parameters.map { parameter ->
            val classifier = parameter.type.classifier as? KClass<*>
                ?: throw IllegalArgumentException("Cannot map the type parameter of ${type.simpleName}.${parameter.name}")
            Target(parameter, parameter.name!!, classifier, json[parameter.name])
        }
        return RowMapper { row ->
            val positions = row.columns.positionsFor(targets) { IntArray(targets.size) { position(targets[it], row.columns, type) } }
            val arguments = Array(targets.size) { targets[it].read(row, positions[it], type) }
            if (OMITTED !in arguments) constructor.call(*arguments)
            else constructor.callBy(targets.indices.filter { arguments[it] !== OMITTED }.associate { targets[it].parameter to arguments[it] })
        }
    }

    private fun position(target: Target, columns: RowColumns, type: KClass<*>): Int = when {
        target.name in columns -> columns.indexOf(target.name)
        target.optional || target.nullable -> NO_COLUMN
        else -> throw IllegalStateException(
            "No result column matches ${type.simpleName}.${target.name}. Available columns: ${columns.names.joinToString()}",
        )
    }

    /** A constructor parameter and the conversion of its column. */
    private class Target(val parameter: KParameter, val name: String, val classifier: KClass<*>, val codec: JsonColumns.Codec?) {
        val optional = parameter.isOptional
        val nullable = parameter.type.isMarkedNullable

        /** Returns [OMITTED] if the constructor default applies. */
        fun read(row: Row, position: Int, type: KClass<*>): Any? {
            if (position == NO_COLUMN) return if (optional) OMITTED else null
            val value = if (codec == null) row.read(position, classifier, name)
            else row.read(position, SqlJson::class, name)?.let { codec.decode(it.text) }
            if (value != null || nullable) return value
            if (optional) return OMITTED
            throw IllegalStateException("The column for non-nullable parameter ${type.simpleName}.$name is NULL")
        }
    }

    private const val NO_COLUMN = -1
    private val OMITTED = Any()
}
