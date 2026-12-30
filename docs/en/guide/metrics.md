---
description: Collect HTTP, blocking work, connection pool, messaging, and JVM metrics with Prometheus
---

# Prometheus metrics

Add the `vaxcer-metrics` module to collect HTTP, blocking work, connection pool, and messaging metrics with Prometheus.

```kotlin
implementation("org.vaxcer:vaxcer-metrics:1.5.0")
```

Metrics are off by default. Turn them on in `profile.toml` and start the app with `runVaxcer`.

```toml
[vaxcer.metrics]
enabled = true
path = "/metrics"
jvm = true
event-loop-lag-interval = "1s"
```

Set the Prometheus scrape target to the address of the app and `/metrics`. If you changed `path`, use the configured path. If you use the security module, grant the scraper access to that GET route. The response format follows the scraper's `Accept` header.

The scrape response contains the following metrics. To get the number of observations of a histogram, append `_count` to its name.

| Metric | Labels | What it measures |
|---|---|---|
| `vaxcer_http_request_duration_seconds` | `method`, `route`, `status`, `outcome` | Time from request dispatch until the last write completes or the connection closes |
| `vaxcer_http_requests_active` | None | Requests in progress, including those waiting for the last write or disconnect |
| `vaxcer_http_requests_rejected_total` | None | Requests rejected with 503 at the server-wide limit for concurrent requests |
| `vaxcer_http_response_write_timeouts_total` | None | Response streams closed after the write time limit |
| `vaxcer_event_loop_lag_seconds` | `loop` | Delay between the scheduled time and the actual start of a task on an I/O event loop |
| `vaxcer_blocking_running` | None | Tasks running on workers |
| `vaxcer_blocking_pending` | None | Tasks waiting for a free worker |
| `vaxcer_blocking_queue_wait_seconds` | None | Time that tasks spent in the worker queue |
| `vaxcer_blocking_rejected_total` | `reason` | Rejected tasks. `full` when the queue is full, `timeout` when the wait exceeds its time limit |
| `vaxcer_db_pool_acquired` | None | SQL pool connections in use |
| `vaxcer_db_pool_idle` | None | SQL pool connections that are idle and available |
| `vaxcer_db_pool_max` | None | Maximum number of connections in the SQL pool |
| `vaxcer_db_pool_pending` | None | Requests waiting for a SQL connection |
| `vaxcer_db_pool_acquire_seconds` | [`outcome`](#database-connection-pool) | Time to acquire a SQL connection |
| `vaxcer_message_attempts_total` | `group`, `destination`, `outcome` | Attempts to process a message. `outcome` is `success` or `failure`, and each retry counts as an attempt |
| `vaxcer_message_age_seconds` | `group`, `destination` | Time from the message timestamp until processing succeeds. Messages without a timestamp are excluded |
| `vaxcer_message_offset_lag` | `group`, `destination`, `partition` | Difference between the last processed position and the end offset of a Kafka partition |
| `vaxcer_grpc_call_duration_seconds` | `side`, `method`, `status` | Duration of [gRPC](./grpc) calls. `side` is `server` or `client` |
| `vaxcer_mongodb_pool_*` | See [MongoDB](./data/mongodb) | State of the MongoDB connection pools and time to acquire a connection |
| `jvm_*` | Depend on the metric | JVM memory, threads, and garbage collection |

In `vaxcer_http_request_duration_seconds`, `route` holds the registered path pattern, such as `/orders/{id}`. Requests that match no route or finish before routing use `UNMATCHED`. `outcome` is `complete` when the whole response was sent and `incomplete` when it was cut off. `status` is `UNKNOWN` for requests that finish before a status code is set. Requests that the server rejects before dispatch are not recorded.

Kafka and RabbitMQ subscriptions record the message metrics. `destination` is the Kafka topic or the RabbitMQ queue. Only Kafka subscriptions measure `vaxcer_message_offset_lag`, at regular intervals. Gaps in the offsets, for example from log compaction, can make it differ from the number of waiting messages.

By default, event loop lag is measured once per second. Set `event-loop-lag-interval = "0s"` to turn off only this measurement. If loop lag stays low while queue wait times rise, check the duration and queue length of [blocking work](./execution-model).

To add metrics of your app, inject `io.prometheus.metrics.model.registry.PrometheusRegistry` into a constructor and register them there. They appear in the same response as the vaxcer metrics.

## Database connection pool

When `vaxcer-data` creates the [R2DBC pool](./data/rdb/), the metrics module reads pool counts on each scrape. If `vaxcer_db_pool_acquired` stays near `vaxcer_db_pool_max` and `vaxcer_db_pool_pending` grows, check how long callers hold connections.

`vaxcer_db_pool_acquire_seconds` is the time from requesting a connection until the caller receives it or the request fails or is cancelled. It includes waiting, connection creation, and pool validation. Connection checks at startup and health checks also record one outcome per attempt.

| `outcome` | Meaning |
|---|---|
| `success` | The pool supplied a connection. |
| `timeout` | The pool or driver reported a timeout during acquisition. |
| `cancelled` | The caller cancelled the request while waiting, including when its own time limit expired. |
| `error` | Acquisition failed for another reason. |

Acquisition time does not include query execution or connection release. Queries that reuse the current transaction or a supplied connection add no acquisition attempts.
