package org.vaxcer.data

/** SQL dialects and their placeholder syntax for named parameters. */
public enum class Dialect(public val driver: String) {
    POSTGRESQL("postgresql"),
    MYSQL("mysql"),
    MARIADB("mariadb"),
    H2("h2"),
    SQLSERVER("sqlserver"),
    ORACLE("oracle");

    /** [index] starts at zero. PostgreSQL uses `$1` for the first parameter and SQL Server uses `@p0`. Other dialects use `?`. */
    internal fun placeholder(index: Int): String = when (this) {
        POSTGRESQL -> "\$${index + 1}"
        SQLSERVER -> "@p$index"
        else -> "?"
    }

    /** Whether repeated occurrences of a parameter name can share one placeholder. */
    internal val reusesPlaceholders: Boolean get() = this == POSTGRESQL

    /** MySQL and MariaDB use the same rules for finding named parameters. */
    internal val syntax: SqlSyntax
        get() = when (this) {
            POSTGRESQL -> SqlSyntax.POSTGRESQL
            MYSQL, MARIADB -> SqlSyntax.MYSQL
            H2 -> SqlSyntax.H2
            SQLSERVER -> SqlSyntax.SQLSERVER
            ORACLE -> SqlSyntax.ORACLE
        }

    /** Counts rows as a 64-bit integer. SQL Server's COUNT returns a 32-bit integer and fails on larger counts. */
    internal val countRows: String get() = if (this == SQLSERVER) "COUNT_BIG(*)" else "COUNT(*)"

    public companion object {
        /** Finds the dialect for an R2DBC driver name. `mssql` is an alias of `sqlserver`. */
        public fun fromDriver(driver: String): Dialect =
            entries.firstOrNull { it.driver.equals(driver, ignoreCase = true) }
                ?: SQLSERVER.takeIf { driver.equals("mssql", ignoreCase = true) }
                ?: throw IllegalArgumentException("Unsupported database driver '$driver'. Supported drivers: ${entries.joinToString { it.driver }}")
    }
}
