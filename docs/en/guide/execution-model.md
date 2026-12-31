---
description: How event loops handle requests and where to run blocking calls
---

# Execution model

By default, handlers run on Netty event loops. Run code that blocks the thread, such as JDBC calls, on the worker pool with `@Blocking` or `blocking { }`.

## Event loop

Both regular and `suspend` handlers run on the event loop thread that received the request. When a coroutine suspends, the thread serves other requests. The coroutine resumes on the same event loop.

One event loop thread serves multiple connections. If a handler calls JDBC, `Thread.sleep`, file I/O, or a blocking HTTP client on that thread, other requests on the same event loop also wait until the call finishes.

vaxcer can decode a [large JSON request body](./json#large-bodies) on `Dispatchers.Default`. Even then, the handler runs on the event loop, or on the worker pool if you use `@Blocking`.

## Blocking calls

If the whole handler blocks, annotate the function with `@Blocking`. Applying the annotation to a controller class runs all its handlers on the worker pool.

```kotlin
import org.vaxcer.web.annotation.Blocking

@GetMapping("/report")
@Blocking
fun report(): Report = legacyJdbcDao.loadReport()
```

If a `@Blocking` handler returns a streaming response as a `Flow`, that `Flow` also runs on the worker pool. If the client disconnects, vaxcer cancels the coroutine of the `Flow`.

If only part of the handler blocks, wrap that call in `blocking { }`. This example reads a file size on a worker.

```kotlin
import org.vaxcer.runtime.blocking
import java.nio.file.Files
import java.nio.file.Path

@GetMapping("/report/size")
suspend fun reportSize(): Map<String, Long> {
    val bytes = blocking { Files.size(Path.of("data", "report.csv")) }
    return mapOf("bytes" to bytes)
}
```

### Limit the worker queue

By default, up to 64 blocking tasks run at once. Other tasks wait without a limit on queue size or wait time. To limit the queue, set `max-pending` and `queue-timeout` in `profile.toml`.

```toml
[vaxcer.blocking]
threads = 64
max-pending = 256
queue-timeout = "500ms"
```

With these settings, when all 64 workers are busy, up to 256 tasks wait. If the queue is full, vaxcer rejects the next task immediately. With `max-pending = 0`, vaxcer rejects a task as soon as no worker is free.

vaxcer also rejects a task that has waited 500 ms for a worker. Running time does not count toward this limit. A coroutine releases its worker when it suspends, so it can wait again or be rejected when it resumes. A nested `blocking { }` call on a worker uses the same worker.

When a task is rejected, the server responds as follows.

- For an HTTP request, the default error handler returns `503 Service Unavailable`. If the response headers have already been sent, the server stops the stream.
- If a WebSocket handler does not handle the rejection exception, the server closes the session with code 1013 (Try Again Later).

If a task started with `launch(BlockingDispatcher.dispatcher)` is rejected, only the child coroutine is cancelled and the parent can still complete normally. If the caller must detect the rejection, use `blocking { }` or `async(BlockingDispatcher.dispatcher) { ... }.await()`.

If the cleanup code of a blocking handler calls a `suspend` function, use `withContext(NonCancellable + Dispatchers.IO) { ... }` for that cleanup. With `NonCancellable` alone, the worker queue can reject the coroutine when it resumes. Keep this block short and do not call `blocking { }` in it.

## Blocking detection

When a coroutine runs on an event loop thread for at least `vaxcer.blocking.warn-threshold` (200 ms by default) without suspending, vaxcer logs the stack trace of the thread as a warning. Find the blocking call in the stack trace and move it to `@Blocking` or `blocking { }`. You can use detection in production. To turn it off, set `vaxcer.blocking.detection = false`.

## Request context

Use `RequestContext` to read the request ID or store values for one request. A coroutine reads the same values after it resumes on another thread. Take it as a handler parameter, or call `currentRequestContext()` in a `suspend` function.

```kotlin
import org.vaxcer.runtime.currentRequestContext

suspend fun audit() {
    val ctx = currentRequestContext()     // Throws outside a request. Use currentRequestContextOrNull() to get null.
    log.info("request {}", ctx.requestId)
    ctx["userId"] = 42                    // Request-scoped attribute
}
```

## Request IDs and logging

To include the request ID in logs, add `requestId` from the SLF4J MDC to your log pattern.

```xml
<pattern>%d %-5level [%X{requestId}] %logger - %msg%n</pattern>
```

The server uses the `X-Request-Id` request header as the request ID. The value must have 1 to 128 characters and contain only letters, digits, and `-_.:`. If the header is missing or invalid, the server creates a new ID. If the handler does not set `X-Request-Id` in the response, the server adds the same ID to the response headers.

To add other values to the logs, use `org.vaxcer.runtime.withLoggingContext`. Inside a `withLoggingContext("orderId" to id) { ... }` block, the MDC value stays available when the coroutine moves to another thread.

## Connections

- HTTP/1.1 processes one request at a time per connection to preserve response order. With HTTP/2 or HTTP/3 enabled, one connection can handle several requests at the same time.
- Disconnecting the client cancels the active handler coroutine.
- If no HEAD handler is defined, the server runs the GET handler and omits the response body.

For transport selection and native library dependencies, see [Select a Netty transport](./server#transport){#transport}.

## Background jobs {#fixed-delay-background-jobs}

<span id="cron-jobs"></span>

Use a [fixed delay](./background-jobs#fixed-delay-jobs) to wait between runs or a [cron expression](./background-jobs#cron-jobs) to run at a specific time.
