package io.vaxcer.data

import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/** Single-table operations on the supplied client's connection and transaction. */
public class EntityTable<T : Any, ID : Any> @JvmOverloads @PublishedApi internal constructor(
    client: DatabaseClient,
    type: KClass<T>,
    private val idType: KClass<ID>,
    name: String,
    private val id: KProperty1<T, ID?>,
    columns: Map<out KProperty1<T, *>, String>,
    json: JsonColumns<T> = JsonColumns(),
) : MappedTable<T>(client, type, name, listOf(id), columns, json) {
    public suspend fun findById(id: ID): T? =
        client.sql(mapping.selectById).bindColumn("id", id, idType).map(rowMapper).oneOrNull()

    public suspend fun count(filter: TableWhere<T>.() -> Unit = {}): Long {
        val where = TableWhere(mapping, client.database).apply(filter)
        val query = client.sql("SELECT ${mapping.dialect.countRows} FROM ${mapping.tableSql}" + where.whereSql())
        where.bindConditions(query::bindColumn)
        return query.mapTo<Long>().one()
    }

    /** Inserts one row. A null ID requests a database-generated key. Returns the key in either case. */
    public suspend fun insert(entity: T): ID {
        val key = id.get(entity)
        val query = client.sql(if (key == null) mapping.insertGenerated else mapping.insertAssigned)
        mapping.forEachValue(entity, query::bindColumn)
        if (key == null) {
            // SQL Server returns the key through the OUTPUT clause. Its driver can only read identity values.
            if (mapping.dialect == Dialect.SQLSERVER) return query.mapTo(idType).one()
            return query.executeReturningKey(mapping.generatedKey, idType)
        }
        query.bindColumn("id", key, idType).execute()
        return key
    }

    /** Writes all non-key constructor properties and returns the driver's affected row count. */
    public suspend fun update(entity: T): Long {
        val key = requireNotNull(id.get(entity)) { "Updating a row requires a non-null ID" }
        val sql = requireNotNull(mapping.updateById) { "Updating a row requires at least one non-key column" }
        val query = client.sql(sql).bindColumn("id", key, idType)
        mapping.forEachValue(entity, query::bindColumn)
        return query.execute()
    }

    public suspend fun deleteById(id: ID): Long =
        client.sql(mapping.deleteById).bindColumn("id", id, idType).execute()

    /** Updates one mapped property without reading or rewriting the other columns. */
    public suspend fun <V> updateById(id: ID, property: KProperty1<T, V>, value: V): Long {
        val column = mapping.column(property)
        column.checkValue(value)
        return client.sql(mapping.updateColumn(column))
            .bindColumn("value", column.encode(value), column.storageType)
            .bindColumn("id", id, idType)
            .execute()
    }
}

internal class TableMapping<T : Any>(
    val dialect: Dialect,
    table: String,
    type: KClass<T>,
    primaryKey: List<KProperty1<T, *>>,
    overrides: Map<out KProperty1<T, *>, String>,
    json: Map<KProperty1<T, *>, JsonColumns.Codec> = emptyMap(),
) {
    constructor(
        dialect: Dialect,
        table: String,
        type: KClass<T>,
        id: KProperty1<T, *>,
        overrides: Map<out KProperty1<T, *>, String>,
        json: Map<KProperty1<T, *>, JsonColumns.Codec> = emptyMap(),
    ) : this(dialect, table, type, listOf(id), overrides, json)

    internal class Column<T>(
        val property: KProperty1<T, *>,
        val type: KClass<*>,
        val name: String,
        val sql: String,
        val parameter: String,
        private val codec: JsonColumns.Codec?,
    ) {
        val storageType: KClass<*> = if (codec == null) type else SqlJson::class

        fun requireComparableTo(other: Column<*>) {
            require(storageType != SqlJson::class && other.storageType != SqlJson::class) {
                "Use explicit SQL to compare JSON columns in joins or subqueries"
            }
            require(type == other.type) { "Columns ${property.name} and ${other.property.name} must have matching types" }
        }

        fun encode(value: Any?): Any? = if (value == null || codec == null) value else SqlJson(codec.encode(value))

        fun checkValue(value: Any?) {
            require(if (value == null) property.returnType.isMarkedNullable else type.isInstance(value)) {
                "Invalid value for mapped property ${property.name}: expected ${property.returnType}"
            }
        }
    }

    val keys: List<Column<T>>
    val idColumn: String get() = keys.single().sql

    /** The H2 driver looks up the key column by its plain name. Other drivers insert the name into SQL. */
    val generatedKey: String get() = if (dialect == Dialect.H2) keys.single().name else idColumn
    val projection: String
    val selectAll: String
    val selectById: String
    val insertGenerated: String
    val insertAssigned: String
    val updateById: String?
    val deleteById: String
    private val values: List<Column<T>>
    private val byProperty: Map<KProperty1<T, *>, Column<T>>
    val tableSql: String

    init {
        require(type.isData) { "Table mapping requires a data class: ${type.qualifiedName}" }
        tableSql = table.split('.').joinToString(".") { quote(it, dialect) }
        val properties = type.memberProperties.associateBy { it.name }
        val columnNames = overrides.entries.associate { it.key.name to it.value }
        require(primaryKey.isNotEmpty() && primaryKey.distinct().size == primaryKey.size) { "Specify distinct primary key properties" }
        val id = primaryKey.singleOrNull()
        val columns = requireNotNull(type.primaryConstructor).parameters.mapIndexed { index, parameter ->
            val property = properties.getValue(requireNotNull(parameter.name))
            property.isAccessible = true
            val column = columnNames[property.name] ?: snakeCase(property.name)
            val valueType = parameter.type.classifier as? KClass<*>
                ?: throw IllegalArgumentException("Table property ${property.name} requires a concrete type")
            Column(property, valueType, column, quote(column, dialect), if (property == id) "id" else "p$index", json[property])
        }
        require(overrides.keys.all { key -> columns.any { it.property == key } }) {
            "Column overrides must refer to mapped constructor properties of ${type.simpleName}"
        }
        require(columns.distinctBy { if (dialect == Dialect.POSTGRESQL) it.sql else it.sql.lowercase() }.size == columns.size) {
            "Duplicate mapped column in $table"
        }
        require(columns.distinctBy { Row.canonical(it.property.name) }.size == columns.size) {
            "Ambiguous result column names in ${type.simpleName}"
        }
        byProperty = columns.associateBy { it.property }
        require(json.keys.all { it in byProperty }) { "JSON codecs must refer to mapped constructor properties" }
        keys = primaryKey.map(::column)
        require(keys.none { it.storageType == SqlJson::class }) { "A JSON property cannot be a primary key" }
        values = columns.filterNot { it in keys }
        projection = columns.joinToString { "${it.sql} AS ${quote(it.property.name, dialect)}" }
        val where = keys.joinToString(" AND ", "WHERE ") { "${it.sql} = :${it.parameter}" }
        selectAll = "SELECT $projection FROM $tableSql"
        selectById = "$selectAll $where"
        deleteById = "DELETE FROM $tableSql $where"
        updateById = if (values.isEmpty()) null else {
            val assignments = values.joinToString { "${it.sql} = :${it.parameter}" }
            "UPDATE $tableSql SET $assignments $where"
        }
        insertAssigned = insertSql(columns)
        insertGenerated = insertSql(values, if (dialect == Dialect.SQLSERVER) " OUTPUT INSERTED.${keys.first().sql}" else "")
    }

    fun insertSql(fields: Collection<Column<T>>, output: String = ""): String {
        if (fields.isEmpty()) return when (dialect) {
            Dialect.MYSQL, Dialect.MARIADB -> "INSERT INTO $tableSql () VALUES ()"
            Dialect.ORACLE -> "INSERT INTO $tableSql (${keys.first().sql}) VALUES (DEFAULT)"
            else -> "INSERT INTO $tableSql$output DEFAULT VALUES"
        }
        val names = fields.joinToString { it.sql }
        val parameters = fields.joinToString { ":${it.parameter}" }
        return "INSERT INTO $tableSql ($names)$output VALUES ($parameters)"
    }

    fun forEachValue(entity: T, bind: (String, Any?, KClass<*>) -> Unit) {
        for (column in values) bind(column.parameter, column.encode(column.property.get(entity)), column.storageType)
    }

    fun column(property: KProperty1<T, *>): Column<T> =
        requireNotNull(byProperty[property]) { "Property '${property.name}' is not a mapped constructor property" }

    internal class JoinProjection(val sql: String, val labels: Map<String, String>)

    fun joinProjection(alias: String): JoinProjection {
        val labels = mutableMapOf<String, String>()
        val fields = byProperty.values.mapIndexed { index, column ->
            val label = "${alias}_$index"
            labels[Row.canonical(column.property.name)] = label
            "$alias.${column.sql} AS $label"
        }
        return JoinProjection(fields.joinToString(), labels)
    }

    fun joinSource(filter: String): String {
        if (filter.isEmpty()) return tableSql
        val fields = byProperty.values.joinToString { it.sql }
        return "(SELECT $fields FROM $tableSql$filter)"
    }

    fun updateColumn(column: Column<T>): String {
        require(column.sql != idColumn) { "Updating the ID column is not supported" }
        return "UPDATE $tableSql SET ${column.sql} = :value WHERE $idColumn = :id"
    }

    private companion object {
        val acronymBoundary = Regex("([A-Z])([A-Z][a-z])")
        val wordBoundary = Regex("([a-z0-9])([A-Z])")

        fun snakeCase(name: String): String =
            name.replace(acronymBoundary, "$1_$2").replace(wordBoundary, "$1_$2").lowercase()

        fun quote(name: String, dialect: Dialect): String {
            require(name.isNotBlank() && '\u0000' !in name) { "SQL identifiers must be nonblank and must not contain NUL" }
            return when (dialect) {
                Dialect.POSTGRESQL -> "\"${name.replace("\"", "\"\"")}\""
                // H2 folds the case of backtick identifiers, so they match tables created with unquoted names.
                Dialect.MYSQL, Dialect.MARIADB, Dialect.H2 -> "`${name.replace("`", "``")}`"
                Dialect.SQLSERVER -> "[${name.replace("]", "]]")}]"
                // Oracle stores unquoted names in uppercase.
                Dialect.ORACLE -> "\"${name.uppercase().replace("\"", "\"\"")}\""
            }
        }
    }
}
