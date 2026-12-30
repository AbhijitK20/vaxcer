---
description: Trace server requests and HTTP client calls with OpenTelemetry, and add trace IDs to logs
---

# Distributed tracing

With the `vaxcer-tracing` module, you can record server requests and HTTP client calls as OpenTelemetry spans. With W3C Trace Context propagation configured, it reads the `traceparent` header of incoming requests and adds the header to `WebClient` and `@HttpClient` calls.

Add the dependency to `build.gradle.kts`.

```kotlin
implementation("org.vaxcer:vaxcer-tracing:1.5.0")
```

Turn on tracing in `profile.toml`. It is off by default.

```toml
[vaxcer.tracing]
enabled = true
```

## Connect an OpenTelemetry SDK

The module uses only the OpenTelemetry API. To send spans to a collector, add an SDK and an exporter. The OpenTelemetry BOM that `vaxcer-tracing` brings in sets their versions.

```kotlin
implementation("io.opentelemetry:opentelemetry-sdk-extension-autoconfigure")
runtimeOnly("io.opentelemetry:opentelemetry-exporter-otlp")
```

The following code configures the SDK from `OTEL_*` environment variables and registers it as a Vaxel.

```kotlin
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel

@Configuration
class TelemetryConfiguration {
    @Vaxel
    fun openTelemetry(): OpenTelemetry = AutoConfiguredOpenTelemetrySdk.initialize().openTelemetrySdk
}
```

Without an `OpenTelemetry` Vaxel, the module uses `GlobalOpenTelemetry`. Without a configured SDK or agent, the default implementation does not record spans.

## Server spans

| Item | Value |
|---|---|
| Name | The method and registered route pattern, such as `GET /users/{id}`. A request that matches no route uses the method alone. |
| Kind | `SERVER` |
| Attributes | `http.request.method`, `http.route`, `url.path`, `url.scheme`, `client.address`, `user_agent.original`, `http.response.status_code` |

The span status is `ERROR` in these cases.

- The response status code is 500 or higher.
- A filter or the response stream failed.
- The server cancelled the request, for example at the request time limit, after a response write timeout, or during shutdown.

A request that was cancelled because the client disconnected does not get `ERROR`.

For a streaming response, the span ends when the stream ends. Calls made inside the stream belong to the same trace. The query string is not recorded. With [forwarded headers](./server#behind-a-reverse-proxy) enabled, `client.address` and `url.scheme` hold the original client's values.

## Client spans

The default `WebClient` and the `@HttpClient` proxies that use it create a span and add a `traceparent` header for each call.

| Item | Value |
|---|---|
| Name | The method alone, such as `GET`. |
| Kind | `CLIENT` |
| Attributes | `http.request.method`, `url.full`, `server.address`, `http.response.status_code`. If the URL has an explicit port, also `server.port`. |

`url.full` omits user information, the query string, and the fragment. A status code of 400 or higher or a failed call sets the span status to `ERROR`. A call that the caller cancels, including with `withTimeout`, does not get `ERROR`.

## Exception events

The `exception` event records only the exception class name (`exception.type`). It omits exception messages and stack traces because these can contain credentials or request URLs.

An exception from a handler becomes an [error response](./errors), so it adds no `exception` event to the server span. The event is recorded when a filter or the response stream fails or the request is cancelled.

## Trace IDs in logs

While a request runs, the MDC keys `traceId` and `spanId` hold the IDs of the current request. Code that runs inside a response stream sees the same values. This example adds `traceId` to a Logback pattern.

```xml
<pattern>%d %-5level [%X{traceId}] %logger - %msg%n</pattern>
```
