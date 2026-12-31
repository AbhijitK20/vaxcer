# RateLimitFilter contention

The [benchmark](vaxcer-app/src/main/kotlin/bench/ratelimit/RateLimitBench.kt) calls `rejectIfLimited` on one shared filter. It measures accepted calls in a loop. It excludes HTTP transport, routing, and the cost of building a 429 response.

The [baseline](https://github.com/vaxcer/vaxcer/blob/61e15407d455d1ea00c7edd0370412e06978f559/vaxcer-web/src/main/kotlin/io/vaxcer/web/filter/RateLimitFilter.kt#L57-L68) locks the filter for every key and clears the map during rollover. The [current filter](../vaxcer-web/src/main/kotlin/org/vaxcer/web/filter/RateLimitFilter.kt) locks only to register a key or start a new window. It publishes a fresh map on rollover. A request for an existing key uses compare-and-set to increment its counter only while quota remains.

## Results

The result depends on the machine. On the Ryzen 5 7600, the current filter handled more calls in every eight-worker workload. On the Apple M4 Pro, it handled fewer calls when all eight workers used one key. On both machines, it reduced p99.9 latency and monitor wait in every eight-worker workload. A single busy key still makes workers compete for the same counter.

Each cell shows the baseline followed by the current filter.

### Ryzen 5 7600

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

With one worker and a 1 ms window, throughput fell by 6.9% and p99.9 rose by 0.5 µs. The current implementation allocates a concurrent map per window and an atomic counter per registered key. The benchmark did not isolate the cost of those allocations.

### Apple M4 Pro

| Workers | Workload | Million calls/s | p99 (µs) | p99.9 (µs) | Wait (ns/call) |
|---:|---|---:|---:|---:|---:|
| 8 | Single | 5.49 → 4.14 | 1.17 → 9.62 | 395.50 → 31.25 | 1,045 → 0 |
| 8 | Uniform | 7.18 → 7.10 | 1.50 → 1.29 | 163.25 → 1.58 | 819 → 0 |
| 8 | Skewed | 5.70 → 6.30 | 1.29 → 3.83 | 374.25 → 6.33 | 1,036 → 0 |
| 8 | Reset | 6.71 → 7.32 | 1.17 → 2.33 | 300.29 → 153.08 | 879 → 406 |
| 1 | Single | 25.44 → 32.83 | 0.08 → 0.04 | 0.25 → 0.08 | 0 → 0 |
| 1 | Uniform | 27.78 → 29.03 | 0.04 → 0.04 | 0.08 → 0.08 | 0 → 0 |
| 1 | Skewed | 27.09 → 29.90 | 0.08 → 0.04 | 0.17 → 0.08 | 0 → 0 |
| 1 | Reset | 27.79 → 25.84 | 0.04 → 0.08 | 0.08 → 0.17 | 0 → 0 |

With eight workers on one key, throughput fell by 25% and p99 rose from 1.17 µs to 9.62 µs, while p99.9 fell from 395.50 µs to 31.25 µs. Uniform traffic, which gained the most on the Ryzen, kept about the same throughput. With one worker and a 1 ms window, throughput fell by 7.0%. We did not measure why the two machines differ.

We kept the change because the eight-worker runs on the Ryzen showed substantial monitor contention even with a single key. The filter lock protects the shared window and the exact `maxKeys` limit. Each atomic counter protects its own quota. The filter still computes `Retry-After` from the shared window and rounds up to whole seconds.

## Method

We ran both versions on December 14, 2026, on an AMD Ryzen 5 7600 (6 cores, 12 hardware threads) with Windows 11 and Temurin 25.0.5.1+2. Each version ran in a fresh JVM with a fixed 512 MiB heap.

On December 30, 2026, we repeated the comparison on an Apple M4 Pro (14 cores) with macOS 27.3.1 and Temurin 25.0.5.1+2. We used the same commits and heap size, and ran each version in three fresh JVMs in alternating order.

Each workload started with a warm-up of 200,000 calls per worker. We measured three rounds of 1,000,000 calls per worker. Each round used a fresh thread pool and a fresh filter with `maxKeys = 4096` and `requests = Int.MAX_VALUE`. Workers reused prebuilt requests.

| Workload | Keys | Window |
|---|---|---|
| Single | One shared key | 1 min |
| Uniform | Cycle through 4,096 keys | 1 min |
| Skewed | Send nine of ten calls to one key. Cycle the rest through 4,096 keys. | 1 min |
| Reset | Cycle through 4,096 keys across repeated window resets | 1 ms |

Each metric is the median of the three rounds, or of all nine rounds on the M4 Pro. Throughput includes timing and key selection. We timed every call with `System.nanoTime()` and combined all worker latencies before calculating percentiles. The clock advanced in 100 ns steps on the Ryzen machine.

Wait is the sum of worker `ThreadMXBean` monitor entry times divided by all calls. The JVM records this time in whole milliseconds per thread. A zero can include waits below that resolution. This metric excludes time spent retrying atomic updates. The reset workload includes calls throughout each window, so it measures the effect of frequent resets on the whole workload.

## Reproduce the comparison

Run the commands at the repository root with JDK 25 on the path. They check out the baseline and the commit that added the benchmark in separate worktrees. Both commits use the `io.vaxcer` package. Placing the baseline JAR first on the classpath replaces the filter and keeps the same benchmark code. The filter on `main` differs from the measured one only in its package name.

On macOS or Linux:

```sh
git worktree add --detach ../vaxcer-rate-control 61e15407d455d1ea00c7edd0370412e06978f559
git worktree add --detach ../vaxcer-rate-current 63acafb77441a6acf9cd9715fde43bc615b68067
./gradlew -p ../vaxcer-rate-control :vaxcer-web:jar
./gradlew -p ../vaxcer-rate-current :benchmarks:vaxcer-app:installDist
lib='../vaxcer-rate-current/benchmarks/vaxcer-app/build/install/vaxcer-app/lib/*'
control='../vaxcer-rate-control/vaxcer-web/build/libs/*'
for run in 1 2 3; do
  java -Xms512m -Xmx512m -cp "$control:$lib" bench.ratelimit.RateLimitBenchKt > "control-$run.csv"
  java -Xms512m -Xmx512m -cp "$lib" bench.ratelimit.RateLimitBenchKt > "current-$run.csv"
done
```

On Windows, use PowerShell. These commands run each version once, as in the Ryzen measurement.

```powershell
git worktree add --detach ../vaxcer-rate-control 61e15407d455d1ea00c7edd0370412e06978f559
git worktree add --detach ../vaxcer-rate-current 63acafb77441a6acf9cd9715fde43bc615b68067
./gradlew.bat -p ../vaxcer-rate-control :vaxcer-web:jar
./gradlew.bat -p ../vaxcer-rate-current :benchmarks:vaxcer-app:installDist
$lib = '../vaxcer-rate-current/benchmarks/vaxcer-app/build/install/vaxcer-app/lib/*'
$control = '../vaxcer-rate-control/vaxcer-web/build/libs/*'
java -Xms512m -Xmx512m -cp "$control;$lib" bench.ratelimit.RateLimitBenchKt
java -Xms512m -Xmx512m -cp $lib bench.ratelimit.RateLimitBenchKt
```

Each run prints one CSV row per measured round. The latency and wait columns use nanoseconds. For each worker count and workload, take the median of every column over all rounds of one version. Three runs give nine rounds.

To check that the baseline run uses the baseline filter, start it once with class loading logs. The source must be the JAR in `vaxcer-rate-control`. On Windows, replace `:` in the classpath with `;`.

```sh
java -Xlog:class+load -cp "$control:$lib" bench.ratelimit.RateLimitBenchKt | grep 'filter.RateLimitFilter source'
```

Remove the worktrees when you finish.

```sh
git worktree remove ../vaxcer-rate-control
git worktree remove ../vaxcer-rate-current
```
