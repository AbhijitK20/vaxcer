---
description: Declare SELECT queries on Kotlin interfaces and generate their implementations with KSP
---

# SQL repositories

Declare a query with `@Select` on a `@Repository` interface. KSP generates the implementation at compile time. Add `vaxcer-data` and apply the [vaxcer KSP processor](../ksp) to the module that declares the interface. The application needs a configured `DatabaseClient`. [Database connections](./rdb/)

## Declare the repository {#declare-repository}

Place the top-level interface in a package your application scans. Declare each query as an abstract `suspend` method. The interface must have no type parameters, superinterfaces, or properties.

```kotlin
package com.example

import io.vaxcer.core.Repository
import io.vaxcer.data.Select

data class RoleSummary(val id: Long, val name: String)

@Repository
interface AccountRoles {
    @Select("""
        SELECT r.id FROM account_roles ar JOIN roles r ON r.id = ar.role_id
        WHERE ar.account_id = :accountId ORDER BY r.id
    """)
    suspend fun findIds(accountId: Long): List<Long>

    @Select("SELECT id, name FROM roles WHERE id = :id")
    suspend fun find(id: Long): RoleSummary?
}
```

Inject `AccountRoles` into your service through its constructor. Calling `findIds(accountId)` returns the role IDs in query order. Calling `find(id)` returns the matching role or `null`. Both methods use the injected `DatabaseClient` and participate in the active `db.transactional` block.

## Bind query parameters

Write one `SELECT` statement per method. Leading comments and one trailing semicolon are allowed. Match each named parameter, such as `:accountId`, to a Kotlin argument. Declare one argument for each name, even if the name occurs more than once. Use database permissions to enforce read-only access.

KSP reports unbound SQL parameters and unused Kotlin arguments together without connecting to a database. It defers names that PostgreSQL and MySQL or MariaDB interpret differently. When the container creates the repository, it checks the names again with the configured database dialect.

## Choose the return type

Use a concrete row type or scalar for `T`. When mapping a row to an object, use SQL aliases where needed to match column names to constructor properties.

| Return type | Empty result | Several rows |
|---|---|---|
| `List<T>` | Empty list | All rows |
| `T?` | `null` | `IllegalStateException` |
| `T` | `NoSuchElementException` | `IllegalStateException` |

Use `DatabaseClient` directly for `WITH` queries, other statement types, custom result mapping, streaming, and writes. [DatabaseClient SQL reference](../../reference/data-access#sql)
