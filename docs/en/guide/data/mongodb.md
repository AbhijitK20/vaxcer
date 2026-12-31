---
description: Configure the MongoDB coroutine client and use transactions, readiness checks, and pool metrics
---

# MongoDB

Add `vaxcer-data-mongodb` to inject the `MongoClient` and `MongoDatabase` types from the MongoDB Kotlin coroutine driver.

```kotlin
dependencies {
    implementation("org.vaxcer:vaxcer-data-mongodb:1.5.0")
}
```

## Configure the connection

Set the connection string and the database name in `profile.toml`. This example reads the connection string from the `MONGODB_URI` environment variable.

```toml
[vaxcer.data.mongodb]
connection-string = "${MONGODB_URI}"
database = "app"

[vaxcer.data.mongodb.pool]
max-size = 20
max-idle-time = "30s"
```

When `connection-string` is set, vaxcer creates one shared client and closes it at shutdown. `database` is the name of the injected `MongoDatabase`. Set the authentication database in the connection string. The application starts even if it cannot connect to MongoDB.

These settings apply separately to the pool for each MongoDB server. If you omit a key, the option in the connection string applies. If there is no option either, the driver default applies.

| Key under `vaxcer.data.mongodb.pool` | Driver default | Behavior |
| --- | --- | --- |
| `min-size` | `0` | Minimum number of connections to keep in the pool |
| `max-size` | `100` | Maximum number of connections in the pool. For no limit, set both `max-size` and `min-size` to `0` |
| `max-idle-time` | `0ms` | Maximum time to keep an unused connection. `0ms` means no limit |
| `max-life-time` | `0ms` | Maximum time to keep a connection. `0ms` means no limit |
| `max-wait-time` | `2m` | Maximum time to wait for a connection from the pool. `0ms` means no wait. A negative value means no limit |

The driver applies durations in whole milliseconds. If the connection string sets `timeoutMS`, the remaining operation timeout controls the pool wait.

## Run transactions {#run-a-transaction}

Connect to a replica set or a sharded cluster to run transactions. Pass the session that `transactional` supplies to each MongoDB operation, and run the operations in sequence.

```kotlin
import com.mongodb.kotlin.client.coroutine.MongoClient
import com.mongodb.kotlin.client.coroutine.MongoDatabase
import org.vaxcer.core.Service
import org.vaxcer.data.mongodb.transactional
import org.bson.Document

@Service
class OrderStore(private val client: MongoClient, private val database: MongoDatabase) {
    suspend fun create(orderId: String) = client.transactional { session ->
        database.getCollection<Document>("orders").insertOne(session, Document("_id", orderId))
        database.getCollection<Document>("orderEvents").insertOne(session, Document("orderId", orderId))
        orderId
    }
}
```

Each call creates a new session and runs the block once. If the block succeeds, the call commits and returns the result of the block. To set transaction options, pass the driver's `TransactionOptions` as `options`.

- If the block fails or is cancelled, the transaction aborts and the original exception reaches the caller.
- If the commit fails, the commit error reaches the caller.
- If the call is cancelled during the commit and the commit succeeds, the call still returns the result of the block. The calling coroutine stays cancelled.

### Run after-commit listeners

[`AFTER_COMMIT` listeners](../di#after-commit) for events published in the block start right after the commit, before the session closes. `transactional` closes the session and then waits for the listeners to finish.

If the block or the commit fails, the listeners do not run. If the call is cancelled during the commit, it returns the result of the block without waiting for the listeners, and the listeners keep running. A listener does not join a SQL transaction, even if this transaction runs inside one.

## Check readiness and pool metrics

The `mongodb` check on `/health/ready` sends a `ping` to the configured database. If the command fails or exceeds the [health check timeout](../health#configuration), the check reports `DOWN`. If you set `vaxcer.health.readiness-include`, add `mongodb` to the list.

If you add [`vaxcer-metrics`](../metrics) and set `vaxcer.metrics.enabled` to `true`, `/metrics` includes the following metrics. Each value is the sum over the server pools of the client that vaxcer created.

| Metric | Value |
| --- | --- |
| `vaxcer_mongodb_pool_acquired` | Connections in use |
| `vaxcer_mongodb_pool_idle` | Open connections that are not in use |
| `vaxcer_mongodb_pool_max` | Sum of the connection limits of all pools. `0` if there is no pool or a pool has no limit |
| `vaxcer_mongodb_pool_pending` | Requests that are waiting for a connection |
| `vaxcer_mongodb_pool_acquire_seconds` | Time from the connection request until the pool reports success or failure. `outcome` is `success`, `timeout`, or `error` |

## Check native images {#native-images}

`vaxcer-data-mongodb` has not been verified in a native image. To deploy a native image, build and run your application with the BSON codecs and authentication settings that it uses. The MongoDB driver provides GraalVM reachability metadata. [MongoDB Kotlin driver release notes](https://www.mongodb.com/docs/drivers/kotlin/coroutine/current/reference/release-notes/#whats-new-in-52)
