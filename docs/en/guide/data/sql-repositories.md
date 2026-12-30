---
description: Declare SELECT queries on Kotlin interfaces and generate their implementations with KSP
---

# SQL repositories

Declare a query with `@Select` on a `@Repository` interface. KSP generates the implementation at compile time. Add `vaxcer-data` and apply the [vaxcer KSP processor](../ksp) in the module that declares the interface. Configure a [datasource](./rdb/) in the application.

## Declare the repository {#declare-repository}

Declare a top-level interface in a package that your application scans. Declare each query as an abstract function. Only functions that return `Flow<T>` can omit `suspend`. The interface cannot have type parameters, superinterfaces, or properties.

```kotlin
package com.example

import org.vaxcer.core.Repository
import org.vaxcer.data.Select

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

Inject `AccountRoles` into your service through its constructor. `findIds(accountId)` returns the role IDs in `ORDER BY` order. `find(id)` returns the role, or `null` if it does not exist. Calls inside a `db.transactional` block join that transaction.

## Bind query parameters

Write one `SELECT` statement per function, and declare a Kotlin argument with the same name as each parameter in the SQL, such as `:accountId`. Declare one argument per name, even if the name occurs several times. Comments before the statement and one trailing semicolon are allowed. To enforce read-only access, set database permissions.

If a name in the SQL and the argument name differ, compilation fails. For example, if the SQL uses `:accountId` and the argument is `id`, the error message lists both names.

KSP does not connect to a database, so it does not check that tables and columns exist. For some names, databases differ on whether the name is a parameter. The container checks these names with the syntax of the configured database when it creates the repository.

## Choose the return type

For `T`, use a row type or scalar type without type arguments, such as `RoleSummary` or `Long`. Elements of `List<T>` and `Flow<T>` cannot be nullable. If a column name differs from the constructor property name, use a SQL alias.

| Return type | Empty result | Several rows |
| --- | --- | --- |
| `List<T>` | Empty list | All rows |
| `Flow<T>` | Completes without emitting a value | Emits one row at a time in query order |
| `T?` | `null` | `IllegalStateException` |
| `T` | `NoSuchElementException` | `IllegalStateException` |

For `WITH` queries, writes, and handwritten result mapping, use [`DatabaseClient`](../../reference/data-access#sql).

## Stream query results {#streaming}

Return the repository's `Flow` from a controller to [stream the response](../streaming) without building a list. The query runs each time the `Flow` is collected. Calling the function alone does not run it.

To send each `Order` as JSON, apply the [serialization plugin](../json).

```kotlin
package com.example

import org.vaxcer.core.Repository
import org.vaxcer.data.DatabaseClient
import org.vaxcer.data.Select
import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.PathVariable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.Serializable

@Serializable
data class Order(val id: Long, val amount: Int)

@Repository
interface OrderRepository {
    @Select("SELECT id, amount FROM orders WHERE user_id = :userId ORDER BY id")
    fun findByUserId(userId: Long): Flow<Order>
}

@Controller
class OrderController(private val orders: OrderRepository) {
    @GetMapping("/users/{userId}/orders")
    fun findAll(@PathVariable userId: Long): Flow<Order> =
        orders.findByUserId(userId)
}

suspend fun firstOrders(db: DatabaseClient, orders: OrderRepository, userId: Long): List<Order> =
    db.transactional { orders.findByUserId(userId).take(10).toList() }
```

To use a transaction, collect the `Flow` inside a `db.transactional` block, as in `firstOrders`. If the block only returns the `Flow`, the query runs after the transaction ends.

Outside a transaction, the query holds one connection until the collection completes, fails, or is cancelled.
