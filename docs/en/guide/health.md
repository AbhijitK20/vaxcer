---
description: Health endpoints for Kubernetes probes and custom HealthIndicator checks
---

# Health checks

By default, an app started with `runVaxcer` serves these paths.

| Path | Use | Response |
|---|---|---|
| `GET /health/live` | Liveness probe | Always 200, with no checks |
| `GET /health/ready` | Readiness probe | Runs every registered `HealthIndicator`. 200 if all are `UP`, 503 if any is `DOWN`. After the server starts a [graceful shutdown](./server#graceful-shutdown), 503 `OUT_OF_SERVICE` without running checks |
| `GET /health` | Same as `/health/ready` | |

```console
$ curl -s localhost:8080/health
{"status":"UP","checks":{"database":{"status":"UP"},"redis":{"status":"UP"}}}
```

This response assumes both SQL and Redis are configured. The `vaxcer-data` module registers the `database` check when `vaxcer.data.datasource.url` is set. The `vaxcer-data-redis` module registers the `redis` check when `vaxcer.data.redis.url` is set. With no registered checks, readiness returns `UP` with an empty `checks` object. Responses carry `Cache-Control: no-store`.

In Kubernetes, configure the probes as follows. A liveness probe that checks external dependencies restarts the pod when the database drops for a moment, so use `/health/live` for liveness.

```yaml
livenessProbe:
  httpGet: { path: /health/live, port: 8080 }
readinessProbe:
  httpGet: { path: /health/ready, port: 8080 }
```

## Configuration

```toml
[vaxcer.health]
enabled = true
path = "/health"
timeout = "5s"
```

A check that does not finish within `timeout` reports `DOWN`. Checks run concurrently. If the database check is cancelled, it finishes without waiting for the borrowed connection to return to the pool.

If a fixed GET route already matches any of the three paths, startup fails. Remove that route, set `vaxcer.health.path` to a different base path, or set `enabled = false` to turn off the built-in endpoint.

## Custom checks

Register a `HealthIndicator` as a Vaxel to add it to the readiness check.

```kotlin
@Service
class PaymentGatewayHealth(private val gateway: PaymentGateway) : HealthIndicator {
    override val name = "payment-gateway"

    override suspend fun check(): Health =
        if (gateway.ping()) Health.up() else Health.down(mapOf("reason" to "ping failed"))
}
```

If a check throws, it reports `DOWN` with only the exception class name. The response does not include the exception message. Values in `details` appear in the response as they are, so do not put passwords or internal addresses there.

## With the security module

With the security module enabled, paths without a rule are denied. Add `PUBLIC` rules so probes can reach their paths without a token.

```toml
[[vaxcer.security.routes]]
method = "GET"
path = "/health/live"
access = "PUBLIC"

[[vaxcer.security.routes]]
method = "GET"
path = "/health/ready"
access = "PUBLIC"
```
