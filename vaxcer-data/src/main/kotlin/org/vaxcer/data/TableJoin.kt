package org.vaxcer.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.reflect.KProperty1

/** Streams each matching pair from an equality join. */
public fun <L : Any, R : Any, K> EntityTable<L, *>.innerJoin(
    other: EntityTable<R, *>,
    leftKey: KProperty1<L, K>,
    rightKey: KProperty1<R, K>,
    configure: TableJoin<L, R>.() -> Unit = {},
): Flow<Pair<L, R>> {
    val join = join(other, leftKey, rightKey, configure)
    if (join.empty) return emptyFlow()
    return join.query(client, outer = false).map { row ->
        val left = rowMapper.map(row.projection(join.left.labels, 0))
        val right = other.rowMapper.map(row.projection(join.right.labels, join.left.labels.size))
        left to right
    }.flow()
}

/** Streams each matching pair and returns a null right entity for unmatched left rows. */
public fun <L : Any, R : Any, K> EntityTable<L, *>.leftJoin(
    other: EntityTable<R, *>,
    leftKey: KProperty1<L, K>,
    rightKey: KProperty1<R, K>,
    configure: TableJoin<L, R>.() -> Unit = {},
): Flow<Pair<L, R?>> {
    val join = join(other, leftKey, rightKey, configure)
    if (join.empty) return emptyFlow()
    return join.query(client, outer = true).map { row ->
        val left = rowMapper.map(row.projection(join.left.labels, 0))
        val marker = join.left.labels.size
        val right = if (row.getOrNull(marker, Int::class) == 1) {
            other.rowMapper.map(row.projection(join.right.labels, marker + 1))
        } else null
        left to right
    }.flow()
}

private fun <L : Any, R : Any, K> EntityTable<L, *>.join(
    other: EntityTable<R, *>,
    leftKey: KProperty1<L, K>,
    rightKey: KProperty1<R, K>,
    configure: TableJoin<L, R>.() -> Unit,
): TableJoin<L, R> {
    require(client.database === other.client.database) { "Joined tables must use the same database" }
    return TableJoin(mapping, other.mapping, leftKey, rightKey, client.database).apply(configure)
}

/** Filters the two inputs before matching and applies ordering and pagination to the joined rows. */
@TableDsl
public class TableJoin<L : Any, R : Any> internal constructor(
    private val leftTable: TableMapping<L>,
    private val rightTable: TableMapping<R>,
    leftKey: KProperty1<L, *>,
    rightKey: KProperty1<R, *>,
    database: Database?,
) {
    private val leftColumn = leftTable.column(leftKey)
    private val rightColumn = rightTable.column(rightKey)
    internal val left = leftTable.joinProjection("l")
    internal val right = rightTable.joinProjection("r")
    private val leftFilter = TableWhere(leftTable, database, "lf")
    private val rightFilter = TableWhere(rightTable, database, "rf")
    private val page = SelectPage(leftTable.dialect, "l.${leftTable.idColumn}", "r.${rightTable.idColumn}")
    internal val empty: Boolean get() = page.empty

    init {
        leftColumn.requireComparableTo(rightColumn)
    }

    public fun filterLeft(block: TableWhere<L>.() -> Unit) { leftFilter.block() }

    /** On a left join, a left row survives even if all its right rows fail this filter. */
    public fun filterRight(block: TableWhere<R>.() -> Unit) { rightFilter.block() }

    public fun orderByLeft(property: KProperty1<L, *>, order: SortOrder = SortOrder.ASC) {
        page.orderBy("l.${leftTable.column(property).sql}", order)
    }

    public fun orderByRight(property: KProperty1<R, *>, order: SortOrder = SortOrder.ASC) {
        page.orderBy("r.${rightTable.column(property).sql}", order)
    }

    public fun limit(size: Int, offset: Long = 0) { page.limit(size, offset) }

    internal fun sql(outer: Boolean): String {
        val lhs = leftTable.joinSource(leftFilter.whereSql())
        val rhs = rightTable.joinSource(rightFilter.whereSql())
        val key = "r.${rightColumn.sql}"
        val marker = if (outer) "CASE WHEN $key IS NULL THEN 0 ELSE 1 END AS right_present, " else ""
        val kind = if (outer) "LEFT" else "INNER"
        return "SELECT ${left.sql}, $marker${right.sql} FROM $lhs l $kind JOIN $rhs r ON l.${leftColumn.sql} = $key" + page.sql()
    }

    internal fun query(client: DatabaseClient, outer: Boolean): Query {
        val query = client.sql(sql(outer))
        leftFilter.bindConditions(query::bindColumn)
        rightFilter.bindConditions(query::bindColumn)
        page.bind(query::bindColumn)
        return query
    }
}
