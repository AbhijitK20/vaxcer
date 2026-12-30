---
description: Run a worker process or a single task without opening an HTTP port
---

# Application modes

Use worker mode to run a long-lived process, such as a Kafka consumer, without opening an HTTP port. Use `runVaxcerContext` to run one task and exit.

| Entry point | HTTP server | Worker startup |
| --- | --- | --- |
| `runVaxcer<App>()` | Started | After the server binds |
| `runVaxcer<App> { mode = ApplicationMode.WORKER }` | Not started | After container initialization |
| `runVaxcerContext<App> { … }` | Not started | Not started |

## Start workers without a server

In `main`, set `mode` to `ApplicationMode.WORKER`. vaxcer starts every registered `ApplicationWorker`, including [background jobs](./background-jobs) and message consumers.

```kotlin
import org.vaxcer.ApplicationMode
import org.vaxcer.runVaxcer

class App

fun main() {
    runVaxcer<App> {
        mode = ApplicationMode.WORKER
    }.awaitTermination()
}
```

In worker mode, `serverOrNull` is `null` on the `VaxcerApplication` that `runVaxcer` returns. Reading `server` or `port` throws `IllegalStateException`. The [health check](./health) endpoints are also unavailable.

When the app shuts down, vaxcer cleans up in this order. It handles workers in the reverse of their start order.

1. Call `beginShutdown()` on each worker.
2. Stop the HTTP server if one is running.
3. Call `stop()` on each worker.
4. Close the container.

If a worker fails in `start()`, app startup also fails. vaxcer then calls `beginShutdown()` and `stop()` on the failed worker too.

## Run a single task

Write the task in the `runVaxcerContext` block. This example enables the `batch` profile and prints the active profiles.

```kotlin
import org.vaxcer.runVaxcerContext

class App

suspend fun main() {
    runVaxcerContext<App>(configure = { profiles("batch") }) {
        println(environment.activeProfiles)
    }
}
```

To look up a service, call `get<CleanupService>()` inside the block. Profiles, configuration precedence, and Vaxel registration follow the same rules as `runVaxcer`. vaxcer creates every Vaxel before it runs the block, so enabled Flyway migrations also run.

The container closes when the block returns, fails, or is cancelled. Finish work that needs a service, such as collecting a stream, inside the block.

### Handle shutdown signals

If the JVM shuts down during the task, vaxcer cancels the task, waits up to five seconds, and closes the container. `runShell` in the [standalone shell](./shell) shuts down the same way. To manage shutdown yourself, set `installShutdownHook = false` in the `configure` block.

### Delay service creation

To read registrations before services are created, use `withPreparedVaxcerContext(App::class) { … }`. Read `vaxelDefinitions` inside the block and call `refresh()` when you need the services. The container closes when the block ends.
