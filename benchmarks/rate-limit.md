# RateLimitFilter contention

The [benchmark](vaxcer-app/src/main/kotlin/bench/ratelimit/RateLimitBench.kt) calls `rejectIfLimited` on one shared filter. It measures accepted calls in a loop. It excludes HTTP transport, routing, and the cost of building a 429 response.

The [baseline](https://github.com/vaxcer/vaxcer/blob/61e15407d455d1ea00c7edd0370412e06978f559/vaxcer-web/src/main/kotlin/io/vaxcer/web/filter/RateLimitFilter.kt#L57-L68) locks the filter for every key and clears the map during rollover. The [current filter](../vaxcer-web/src/main/kotlin/io/vaxcer/web/filter/RateLimitFilter.kt) locks only to register a key or start a new window. It publishes a fresh map on rollover. A request for an existing key uses compare-and-set to increment its counter only while quota remains.

## Results

With eight workers, the current filter handled more calls and reduced p99.9 latency in all four workloads. Uniform traffic benefited most. A single busy key still makes workers compete for the same counter.

Each cell shows the baseline followed by the current filter.

| Workers | Workload | Million calls/s | p99 (µs) | p99.9 (µs) | Wait (ns/call) |
|---:|---|---:|---:|---:|---:|
| 8 | Single | 8.53 → 22.87 | 2.5 → 1.9 | 128.8 → 5.0 | 668 → 0 |
| 8 | Uniform | 10.14 → 93.62 | 3.0 → 0.1 | 85.9 → 0.2 | 531 → 0 |
| 8 | Skewed | 8.22 → 26.30 | 2.7 → 0.6 | 122.5 → 1.7 | 689 → 0 |
| 8 | Reset | 9.72 → 36.73 | 3.3 → 0.6 | 91.8 → 39.2 | 568 → 87 |
| 1 | Single | 12.15 → 14.17 | 0.1 → 0.1 | 0.2 → 0.1 | 0 → 0 |
| 1 | Uniform | 12.98 → 13.73 | 0.1 → 0.1 | 0.1 → 0.1 | 0 → 0 |
| 1 | Skewed | 12.75 → 13.80 | 0.1 → 0.1 | 0.3 → 0.2 | 0 → 0 |
| 1 | Reset | 12.78 → 11.91 | 0.1 → 0.1 | 0.2 → 0.7 | 0 → 0 |

The tradeoff appears with one worker and a 1 ms window. Throughput fell by 6.9% and p99.9 rose by 0.5 µs. The current implementation allocates a concurrent map per window and an atomic counter per registered key. The benchmark did not isolate the cost of those allocations.

We kept the change because the eight-worker runs showed substantial monitor contention even with a single key. The extra synchronization code has two responsibilities. The filter lock protects the shared window and the exact `maxKeys` limit. Each atomic counter protects its own quota. The filter still computes `Retry-After` from the shared window and rounds up to whole seconds.

## Method

We ran both versions on December 14, 2026, on an AMD Ryzen 5 7600 (6 cores, 12 hardware threads) with Windows 11 and Temurin 25.0.5.1+2. Each version ran in a fresh JVM with a fixed 512 MiB heap.

Each workload started with a warm-up of 200,000 calls per worker. We measured three rounds of 1,000,000 calls per worker. Each round used a fresh thread pool and a fresh filter with `maxKeys = 4096` and `requests = Int.MAX_VALUE`. Workers reused prebuilt requests.

| Workload | Keys | Window |
|---|---|---|
| Single | One shared key | 1 min |
| Uniform | Cycle through 4,096 keys | 1 min |
| Skewed | Send nine of ten calls to one key. Cycle the rest through 4,096 keys. | 1 min |
| Reset | Cycle through 4,096 keys across repeated window resets | 1 ms |

Each metric is the median of the three rounds. Throughput includes timing and key selection. We timed every call with `System.nanoTime()` and combined all worker latencies before calculating percentiles. The clock advanced in 100 ns steps on this machine.

Wait is the sum of worker `ThreadMXBean` monitor entry times divided by all calls. The JVM records this time in whole milliseconds per thread. A zero can include waits below that resolution. This metric excludes time spent retrying atomic updates. The reset workload includes calls throughout each window, so it measures the effect of frequent resets on the whole workload.

## Reproduce the comparison

Use PowerShell at the repository root with JDK 25 on the path. The commands build the baseline web module in a separate worktree. Placing that JAR first on the classpath runs both filters with the same benchmark code.

```powershell
git worktree add --detach ../vaxcer-rate-control 61e15407d455d1ea00c7edd0370412e06978f559
./gradlew.bat -p ../vaxcer-rate-control :vaxcer-web:jar
./gradlew.bat :benchmarks:vaxcer-app:installDist
$lib = 'benchmarks/vaxcer-app/build/install/vaxcer-app/lib/*'
java -Xms512m -Xmx512m -cp "../vaxcer-rate-control/vaxcer-web/build/libs/*;$lib" bench.ratelimit.RateLimitBenchKt
java -Xms512m -Xmx512m -cp $lib bench.ratelimit.RateLimitBenchKt
git worktree remove ../vaxcer-rate-control
```

Each command that starts the benchmark prints one CSV row per measured round. The latency and wait columns use nanoseconds.
