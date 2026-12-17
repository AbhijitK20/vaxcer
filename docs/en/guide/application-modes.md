---
description: Run a worker process or a single task without opening an HTTP port
---

# Application modes

Use worker mode for a long-running process such as a Kafka consumer. Use `runVaxcerContext` to run one task and exit.

| Entry point | HTTP server | Worker startup |
| --- | --- | --- |
| `runVaxcer<App>()` | Started | After the server binds |
| `runVaxcer<App> { mode = ApplicationMode.WORKER }` | Off | After container initialization |
| `runVaxcerContext<App> { … }` | Off | Off |

## Start workers without a server

Change the `main` function of your application as follows. Vaxcer starts all registered `ApplicationWorker` instances, including [background jobs](./background-jobs) and message consumers.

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

In worker mode, `app.serverOrNull` is `null`. Accessing `app.server` or `app.port` throws `IllegalStateException`.

When you call `stop()`, Vaxcer calls `beginShutdown()` on the started workers in reverse order. It stops the HTTP server if one is running, calls `stop()` on the workers in reverse order and closes the container. Cleanup includes the worker whose startup failed.

## Run a single task

```kotlin
import org.vaxcer.runVaxcerContext

class App

suspend fun main() {
    runVaxcerContext<App>(configure = { profiles("batch") }) {
        println(environment.activeProfiles)
    }
}
```

Use `get<CleanupService>()` inside the block to resolve a service. All entry points use the same profiles, property precedence and Vaxel registration rules. Initialization creates the Vaxels and runs enabled startup tasks such as Flyway migrations.

The container closes when the block returns, fails or is cancelled. Finish work that needs a service, such as collecting a stream, inside the block.

By default, `runVaxcerContext` and the [standalone shell](./shell) entry point `runShell` register a JVM shutdown hook. When shutdown starts, the hook cancels the task, waits up to five seconds for it to finish and closes the container. If the task finishes first, Vaxcer removes the hook. To manage shutdown yourself, set `installShutdownHook = false` in the `configure` block.

To inspect registrations before creating services, use `withPreparedVaxcerContext(App::class) { … }`. Read `vaxelDefinitions` inside the block and call `refresh()` when you need the services. Leaving the block closes the container.
