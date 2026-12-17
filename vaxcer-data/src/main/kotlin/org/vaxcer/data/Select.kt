package org.vaxcer.data

/** Declares one SELECT statement. Only methods returning a cold `Flow<T>` may omit `suspend`. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
public annotation class Select(val sql: String)

/** A parsed query shared by generated repository methods. Each invocation gets its own bindings. */
public class RepositoryQuery(
    private val client: DatabaseClient,
    sql: String,
    method: String,
    vararg parameters: String,
) {
    private val parsed = NamedSql(sql, client.dialect, selectMethod = method).apply { requireBindings(parameters.toSet(), method) }

    public fun newQuery(): Query = Query(client, parsed.sql, parsed = parsed)
}
