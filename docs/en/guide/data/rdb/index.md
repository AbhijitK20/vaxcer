---
description: Connect to PostgreSQL, MySQL, MariaDB, H2, SQL Server, or Oracle and choose a SQL API for your application
---

# Relational databases (RDB)

## Connections and query APIs {#connect-to-a-database}

Select a database name for its connection settings. Select an API in the same row for dependencies and query examples.

| <span id="external-orms">Database</span> | vaxcer | <span id="exposed">Exposed</span> | <span id="komapper">Komapper</span> |
| --- | --- | --- | --- |
| [PostgreSQL](../postgresql/) | [SQL and table mapping](../postgresql/vaxcer) | [Table DSL](../postgresql/exposed) | [KSP entity mapping](../postgresql/komapper) |
| [MySQL / MariaDB](../mysql-mariadb/) | [SQL and table mapping](../mysql-mariadb/vaxcer) | [Table DSL](../mysql-mariadb/exposed) | [KSP entity mapping](../mysql-mariadb/komapper) |
| [H2](../h2) | [SQL and table mapping](../h2#vaxcer) | [Table DSL](../h2#exposed) | [KSP entity mapping](../h2#komapper) |
| [SQL Server](../sqlserver) | [SQL and table mapping](../sqlserver#vaxcer) | [Table DSL](../sqlserver#exposed) | [KSP entity mapping](../sqlserver#komapper) |
| [Oracle](../oracle) | [SQL and table mapping](../oracle#vaxcer) | [Table DSL](../oracle#exposed) | [KSP entity mapping](../oracle#komapper) |

- [Run Flyway migrations](../flyway) to apply schema changes before the server starts.
- [Declare a SQL repository](../sql-repositories) to generate an implementation for queries on a Kotlin interface.

## vaxcer-data API

- [CRUD](../../../reference/data-access#table-mapping) · [Column names](../../../reference/data-access#columns) · [Write results](../../../reference/data-access#writes) · [Filtering and sorting](../../../reference/data-access#filtering)
- [Aggregates](../../../reference/data-access#aggregates) · [Joins](../../../reference/data-access#joins) · [JSON columns](../../../reference/data-access#json)
- [SQL queries](../../../reference/data-access#sql) · [Parameter binding](../../../reference/data-access#bindings) · [Result mapping](../../../reference/data-access#results) · [Updates and generated keys](../../../reference/data-access#modify-rows)
- [Transactions](../../../reference/data-access#transactions) · [Borrowed connections](../../../reference/data-access#connections) · [ORM transactions](../../../reference/data-access#orm-transactions)
