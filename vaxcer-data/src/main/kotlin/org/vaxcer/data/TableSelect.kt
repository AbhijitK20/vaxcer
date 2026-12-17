package org.vaxcer.data

import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

public enum class SortOrder { ASC, DESC }

/** Builds a SELECT with mapped conditions, ordering, and pagination. */
public class TableSelect<T : Any> internal constructor(mapping: TableMapping<T>, database: Database? = null) :
    TableWhere<T>(mapping, database) {
    private val page = SelectPage(mapping.dialect, *mapping.keys.map { it.sql }.toTypedArray())
    private var lockClause = ""
    internal val locked: Boolean get() = lockClause.isNotEmpty()
    internal val empty: Boolean get() = page.empty

    /** Holds a shared row lock until the collecting transaction ends. H2 and Oracle have no shared row locks. */
    public fun forShare() {
        lock(when (mapping.dialect) {
            Dialect.POSTGRESQL -> " FOR SHARE"
            Dialect.MYSQL, Dialect.MARIADB -> " LOCK IN SHARE MODE"
            Dialect.SQLSERVER -> " WITH (REPEATABLEREAD, ROWLOCK)"
            Dialect.H2, Dialect.ORACLE ->
                throw IllegalArgumentException("forShare is unsupported on ${mapping.dialect}. Use forUpdate")
        })
    }

    /** Locks selected rows for update until the transaction ends. SQL Server uses update locks. Oracle cannot combine this with [limit]. */
    public fun forUpdate() { lock(if (mapping.dialect == Dialect.SQLSERVER) " WITH (UPDLOCK, ROWLOCK)" else " FOR UPDATE") }

    private fun lock(clause: String) {
        require(lockClause.isEmpty() || lockClause == clause) { "Specify one row lock mode per query" }
        lockClause = clause
    }

    /** Adds a sort column. Earlier columns have higher precedence. */
    public fun orderBy(property: KProperty1<T, *>, order: SortOrder = SortOrder.ASC) {
        page.orderBy(mapping.column(property).sql, order)
    }

    /** Uses the key as the last sort column when needed to break ties. */
    public fun limit(size: Int, offset: Long = 0) {
        page.limit(size, offset)
    }

    internal fun pageLimit(size: Int, offset: Long) {
        require(!page.limited) { "Cannot specify limit inside slice or page" }
        page.limit(size, offset)
    }

    internal fun sql(): String {
        // SQL Server takes the lock as a hint on the table.
        if (mapping.dialect == Dialect.SQLSERVER) return mapping.selectAll + lockClause + whereSql() + page.sql()
        require(mapping.dialect != Dialect.ORACLE || !locked || !page.limited) { "Oracle does not support forUpdate with limit" }
        return mapping.selectAll + whereSql() + page.sql() + lockClause
    }

    internal fun bind(bind: (String, Any?, KClass<*>) -> Unit) {
        bindConditions(bind)
        page.bind(bind)
    }
}

internal class SelectPage(private val dialect: Dialect, private vararg val tieBreakers: String) {
    private val ordering = linkedMapOf<String, SortOrder>()
    private var limit: Int? = null
    private var offset: Long = 0
    val limited: Boolean get() = limit != null
    val empty: Boolean get() = limit == 0

    fun orderBy(column: String, order: SortOrder) {
        ordering[column] = order
    }

    fun limit(size: Int, offset: Long) {
        require(size >= 0 && offset >= 0) { "Limit and offset must be nonnegative" }
        this.limit = size
        this.offset = offset
    }

    fun sql(): String = buildString {
        val order = if (limit == null) ordering else LinkedHashMap(ordering).apply {
            tieBreakers.forEach { putIfAbsent(it, SortOrder.ASC) }
        }
        if (order.isNotEmpty()) {
            append(order.entries.joinToString(prefix = " ORDER BY ") { (column, direction) -> "$column $direction" })
        }
        if (limit != null) append(when (dialect) {
            Dialect.POSTGRESQL, Dialect.MYSQL, Dialect.MARIADB -> " LIMIT :limit OFFSET :offset"
            // H2 rejects LIMIT in some compatibility modes.
            Dialect.H2, Dialect.SQLSERVER, Dialect.ORACLE -> " OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY"
        })
    }

    fun bind(bind: (String, Any?, KClass<*>) -> Unit) {
        limit?.let {
            bind("limit", it, Int::class)
            bind("offset", offset, Long::class)
        }
    }
}
