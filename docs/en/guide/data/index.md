---
description: Choose the vaxcer modules for a relational database, MongoDB, Redis, or Kafka
---

# Data modules {#databases}

`vaxcer-data` manages an R2DBC connection pool for relational databases. Set `vaxcer.data.datasource.url` to make `Database` and `DatabaseClient` available for injection.

For MongoDB, Redis, or Kafka messaging, add the corresponding module. The Kafka projection and outbox modules each include both `vaxcer-data-kafka` and `vaxcer-data`.

<!-- Show the new destination when a reader follows an old section link. -->
<div class="data-bookmarks">
  <a id="connect-to-a-database" href="./rdb/#connect-to-a-database" aria-label="Database connections"></a>
  <a id="external-orms" href="./rdb/#external-orms" aria-label="ORM adapters"></a>
  <a id="exposed" href="./rdb/#exposed" aria-label="Exposed"></a>
  <a id="komapper" href="./rdb/#komapper" aria-label="Komapper"></a>
  <a id="flyway" href="flyway" aria-label="Run Flyway migrations"></a>
  <a id="vaxcer-data-api" href="../../reference/data-access" aria-label="vaxcer-data API"></a>
  <a id="crud-with-data-classes" href="../../reference/data-access#table-mapping" aria-label="CRUD"></a>
  <a id="map-tables-and-columns" href="../../reference/data-access#columns" aria-label="Column names"></a>
  <a id="writes-and-return-values" href="../../reference/data-access#writes" aria-label="Write results"></a>
  <a id="filter-and-sort-rows" href="../../reference/data-access#filtering" aria-label="Filtering and sorting"></a>
  <a id="combine-conditions-and-aggregate-rows" href="../../reference/data-access#aggregates" aria-label="Aggregates"></a>
  <a id="join-two-tables" href="../../reference/data-access#joins" aria-label="Joins"></a>
  <a id="json-columns" href="../../reference/data-access#json" aria-label="JSON columns"></a>
  <a id="query-with-sql" href="../../reference/data-access#sql" aria-label="SQL queries"></a>
  <a id="bind-parameters" href="../../reference/data-access#bindings" aria-label="Parameter binding"></a>
  <a id="map-results" href="../../reference/data-access#results" aria-label="Result mapping"></a>
  <a id="modify-rows" href="../../reference/data-access#modify-rows" aria-label="Updates and generated keys"></a>
  <a id="transactions" href="../../reference/data-access#transactions" aria-label="Transactions"></a>
  <a id="use-an-r2dbc-connection-directly" href="../../reference/data-access#connections" aria-label="Borrowed connections"></a>
  <a id="share-a-transaction-between-an-orm-and-vaxcer" href="../../reference/data-access#orm-transactions" aria-label="ORM transactions"></a>
</div>

| What the application needs | Module |
| --- | --- |
| [Access a relational database](./rdb/) | [`vaxcer-data`](../../reference/data-access) |
| [Read and write MongoDB documents](./mongodb) | `vaxcer-data-mongodb` |
| <span id="redis-and-kafka"></span>[Read and write Redis keys](../redis) | `vaxcer-data-redis` |
| [Publish or consume Kafka messages](./kafka/) | `vaxcer-data-kafka` |
| [Maintain a SQL read model from Kafka events](../kafka-projection) | `vaxcer-data-kafka-projection` |
| [Publish a Kafka event after a SQL change commits](../kafka-outbox) | `vaxcer-data-kafka-outbox` |
