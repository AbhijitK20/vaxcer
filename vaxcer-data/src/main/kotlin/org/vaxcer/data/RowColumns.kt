package org.vaxcer.data

import io.r2dbc.spi.RowMetadata
import java.util.IdentityHashMap

/**
 * Column names and positions shared by all rows of a result. Name lookup follows the rules of [Row].
 * The driver maps the rows of a result one at a time, so the caches need no synchronization.
 */
internal class RowColumns private constructor(
    private val all: List<String>,
    private val indices: Map<String, Int>,
    val offset: Int,
    private val labels: Map<String, String>?,
) {
    constructor(metadata: RowMetadata) : this(metadata.columnMetadatas.map { it.name })

    private constructor(all: List<String>) : this(
        all,
        buildMap { all.forEachIndexed { index, name -> merge(Row.canonical(name), index) { _, _ -> AMBIGUOUS } } },
        offset = 0,
        labels = null,
    )

    private val projections = IdentityHashMap<Map<String, String>, RowColumns>(0)
    private val positions = IdentityHashMap<Any, IntArray>(1)

    val names: Collection<String> get() = labels?.values ?: all

    /** Returns the columns of one joined table. [labels] maps its canonical property names to result labels. */
    fun projection(labels: Map<String, String>, start: Int): RowColumns =
        projections.getOrPut(labels) { RowColumns(all, indices, start, labels) }

    /** Returns the positions that [resolve] finds for [mapper] on the first row. */
    inline fun positionsFor(mapper: Any, resolve: () -> IntArray): IntArray = positions.getOrPut(mapper, resolve)

    operator fun contains(column: String): Boolean = Row.canonical(column) in (labels ?: indices)

    /** Returns the position in the whole result row. */
    fun indexOf(column: String): Int {
        val name = if (labels == null) column else labels[Row.canonical(column)]
        val match = name?.let { indices[Row.canonical(it)] }
            ?: throw IllegalArgumentException("No result column named '$column'. Available columns: ${names.joinToString()}")
        val index = if (match == AMBIGUOUS) all.indexOf(name) else match
        require(index >= 0) { "Ambiguous result column '$column'. Use an exact column name: ${names.joinToString()}" }
        return index
    }

    private companion object {
        const val AMBIGUOUS = -1
    }
}
