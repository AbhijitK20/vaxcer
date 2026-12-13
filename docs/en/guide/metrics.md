---
description: Collect HTTP, messaging, and JVM metrics with Prometheus
---

# Prometheus metrics

Add the `vaxcer-metrics` module to collect HTTP and messaging metrics with Prometheus.

```kotlin
implementation("io.github.vaxcer:vaxcer-metrics:1.5.0")
```

If you used `vaxcer-matric`, change the dependency to `vaxcer-metrics` and update imports from `io.vaxcer.matric` to `io.vaxcer.metrics`. Move any settings under `[metrics]` to `[vaxcer.metrics]`.

Metrics are disabled by default. Enable them in `application.toml` and start the application with `runVaxcer`.

```toml
[vaxcer.metrics]
enabled = true
path = "/metrics"
jvm = true
event-loop-lag-interval = "1s"
```

Set the Prometheus scrape target to the application's address and `/metrics`. If you changed `path`, use the configured path. If the security module is enabled, grant the scraper access to that GET route. The response format follows the scraper's `Accept` header.

| Metric | What it measures |
|---|---|
| `vaxcer_http_request_duration_seconds` | Time from request dispatch until the last write completes or the connection closes. Use the histogram's `_count` for the request count. |
| `vaxcer_event_loop_lag_seconds` | Delay between the scheduled time and actual start of a sample on each I/O event loop (`loop`). |
| `vaxcer_http_requests_active` | Requests in progress, including those waiting for the final write or disconnect. |
| `vaxcer_http_requests_rejected_total` | Requests that received 503 because the server reached its concurrency limit. |
| `vaxcer_http_response_write_timeouts_total` | Response streams closed after a write timeout. |
| `vaxcer_blocking_running` | Tasks executing on blocking workers. |
| `vaxcer_blocking_pending` | Tasks waiting for a blocking worker. |
| `vaxcer_blocking_queue_wait_seconds` | Time tasks spent in the blocking queue. |
| `vaxcer_blocking_rejected_total` | Tasks rejected because the queue was full (`reason="full"`) or the wait expired (`reason="timeout"`). |
| `vaxcer_message_attempts_total` | Successful and failed attempts by subscription group and destination. Each retry counts as an attempt. |
| `vaxcer_message_age_seconds` | Time from the Kafka record timestamp until processing succeeds. Recorded for subscriptions and SQL projections. |
| `vaxcer_message_offset_lag` | Difference between the last processed position and the Kafka end offset, sampled periodically per subscription and partition. Log compaction can leave gaps in offsets. |
| `jvm_*` | JVM memory, threads, and garbage collection. |

HTTP duration labels use the registered route pattern. Requests that finish before routing use `UNMATCHED`. Interrupted responses use `outcome="incomplete"`. The histogram excludes requests rejected before dispatch.

The server samples event loop lag once per second by default. Set `event-loop-lag-interval = "0s"` to disable only lag sampling. If loop lag stays low while queue wait times rise, check the duration and queue length of [blocking work](./execution-model).

`vaxcer_message_age_seconds` measures time in seconds. `vaxcer_message_offset_lag` measures an offset difference, which can differ from the number of waiting messages.

Register custom metrics with a constructor-injected `io.prometheus.metrics.model.registry.PrometheusRegistry`. They appear in the same response as the framework metrics.
