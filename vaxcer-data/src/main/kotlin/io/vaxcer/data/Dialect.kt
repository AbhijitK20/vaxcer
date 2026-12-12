package io.vaxcer.data

/** SQL dialects and their placeholder syntax for named parameters. */
public enum class Dialect(public val driver: String) {
    POSTGRESQL("postgresql"),
    MYSQL("mysql"),
    MARIADB("mariadb"),
    H2("h2");

    /** [index] starts at zero. PostgreSQL uses `$1` for the first parameter. Other dialects use `?`. */
    internal fun placeholder(index: Int): String = when (this) {
        POSTGRESQL -> "\$${index + 1}"
        else -> "?"
    }

    /** Whether repeated occurrences of a parameter name can share one placeholder. */
    internal val reusesPlaceholders: Boolean get() = this == POSTGRESQL

    /** Whether the dialect follows MySQL rules, such as backslash escapes and `#` comments. */
    internal val usesMySqlSyntax: Boolean get() = this == MYSQL || this == MARIADB

    public companion object {
        /** Finds the dialect for an R2DBC driver name. */
        public fun fromDriver(driver: String): Dialect =
            entries.firstOrNull { it.driver.equals(driver, ignoreCase = true) }
                ?: throw IllegalArgumentException("Unsupported database driver '$driver'. Supported drivers: ${entries.joinToString { it.driver }}")
    }
}
