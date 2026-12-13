---
description: Schedule recurring work with a fixed delay or a five-field cron expression.
---

# Background jobs

Use `fixedDelayWorker` to wait a set interval after a task finishes. Use `cronWorker` to run a task at a specific local time.

Register the worker as an `@Vaxel` in a `@Configuration` class. Both examples use an application-provided `Cache` with a `removeExpired()` method.

## Run a task after a fixed delay {#fixed-delay-jobs}

This worker starts its first cleanup after five seconds. Each time cleanup finishes, the worker waits one minute before starting again.

```kotlin
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.fixedDelayWorker
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Configuration
class CacheJobs {
    @Vaxel
    fun cleanup(cache: Cache): ApplicationWorker =
        fixedDelayWorker("cache-cleanup", interval = 1.minutes, initialDelay = 5.seconds) {
            cache.removeExpired()
        }
}
```

Omit `initialDelay` to run immediately on startup. Both durations must be finite. Use a positive `interval` and a nonnegative `initialDelay`.

## Run a task at a specific time {#cron-jobs}

This worker removes expired entries at 03:00 every day in Seoul. If you omit `zone`, it uses UTC.

```kotlin
import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.Configuration
import io.vaxcer.core.Vaxel
import io.vaxcer.cronWorker
import java.time.ZoneId

@Configuration
class NightlyJobs {
    @Vaxel
    fun nightlyCleanup(cache: Cache): ApplicationWorker =
        cronWorker("nightly-cleanup", expression = "0 3 * * *", zone = ZoneId.of("Asia/Seoul")) {
            cache.removeExpired()
        }
}
```

The first run starts at the next matching minute after the worker starts. If the example worker starts at 03:00:10 in Seoul, its first run is at 03:00 the next day. The worker skips runs missed while the application was down or the previous run was active.

Daylight saving transitions can remove or repeat a local time. The worker skips missing times. A repeated time can trigger a run at each occurrence. If the zone has no future matching time, the worker logs a warning and stops.

## Cron expressions {#cron-expressions}

Write five numeric fields separated by spaces.

| Minute | Hour | Day of month | Month | Day of week |
| --- | --- | --- | --- | --- |
| 0–59 | 0–23 | 1–31 | 1–12 | 0–7 (0 and 7 are Sunday) |

Use `*` for all values, commas for a list (`1,3,5`), and a hyphen for an inclusive range (`1-5`). To select values at regular intervals, append a slash and a positive integer to `*` or a range. For example, `9-17/2` in the hour field selects 9, 11, 13, 15, and 17.

| Cron expression | Run times |
| --- | --- |
| `*/15 9-17 * * 1-5` | Every 15 minutes from 09:00 through 17:45 on weekdays |
| `0 3 1 * 1` | At 03:00 on the first of each month and every Monday |

If either day field starts with `*`, both day fields must match. Otherwise, either field can match.

Registration throws `IllegalArgumentException` for invalid syntax or an expression with no possible date, such as April 31 (`0 3 31 4 *`).

## Worker lifecycle {#worker-lifecycle}

By default, each instance starts its workers after the server binds to its port. In [worker mode](./application-modes), workers start after container initialization. Runs of the same worker never overlap. If a task throws an exception, the worker logs its name and the exception, then follows its usual schedule. Other workers continue to run.

During shutdown, Vaxcer cancels each pending wait or active task and waits for cleanup to finish. Use suspending calls that respond to cancellation. A blocking call that ignores cancellation can delay shutdown.
