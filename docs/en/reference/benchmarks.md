---
description: HTTP throughput, latency, and server CPU per request for Vaxcer, Ktor, and Spring WebFlux
---

# Benchmarks

On December 13, 2026, we ran Vaxcer 1.5.0-SNAPSHOT, Ktor 3.6.2, and Spring WebFlux with Spring Boot 4.2.0 in sequence on one machine. Both Vaxcer applications used the same controller source. One used reflection. The other used KSP to generate controller calls.

We used [commit `c20fe04`](https://github.com/vaxcer/vaxcer/tree/c20fe043e3a0e7ed9679f36c731c9ea9eaa33d2e). The [December 12 run](https://github.com/vaxcer/vaxcer/blob/47432d9600b6940a53cf59ffad204987d9d805ab/docs/en/reference/benchmarks.md) used an Apple M4 Pro running macOS. The hardware and operating system changed, so these runs cannot isolate the effect of upgrading Vaxcer.

See [HTTP heap allocation and GC](#http-costs) for the Vaxcer workload measurements.

## Environment and method

- AMD Ryzen 5 7600 (6 cores, 12 threads), Ubuntu 24.04.5 LTS on WSL 2, Eclipse Temurin 25.0.5.1+2. Each server used `-Xms1g -Xmx1g`. The server and load generator shared the CPU.
- Each application ran in a fresh JVM. We measured each path once in the order shown, with a five-second warm-up and a ten-second measurement window per path. The Netty load generator used six threads. Each keep-alive connection sent its next request after receiving a response.
- Vaxcer and WebFlux used annotated controllers. Ktor used its routing DSL. All four applications used Jackson. Ktor serialized JSON through its `ContentNegotiation` plugin.
- Measurement started after all connection attempts finished. Throughput and latency include only requests sent and completed within the measurement window. Errors include connection failures, exceptions, and responses with a status other than HTTP 200. This comparison did not check response bodies.
- Server CPU per request is the change in process CPU time (user and system time, including GC) divided by the completed request count. On this system, `ps -o time=` reports cumulative CPU time in whole seconds. For one million completed requests, a one-second step represents 1 µs per request.

`GET /users/42?q=hello` reads a path variable and a query parameter and returns JSON. It makes no database calls, so these results do not measure the cost of mapping SQL rows.

Set `JAVA_HOME` to JDK 25 and run this command from the repository root to measure all four applications and install the runner for the single-path experiments. To exclude KSP, omit `-PbenchArgs`. The runner saves each report to `build/benchmarks/run-<timestamp>.md`. On Linux, use `lscpu` to check the CPU model if the report shows a `sysctl` error.

```sh
./gradlew :benchmarks:runner:installDist :benchmarks:runner:bench \
    '-PbenchArgs=--targets vaxcer,ksp,ktor,spring'
```

## Plaintext (`GET /plaintext`, 128 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 241,288 | 0.28 ms | 4.51 ms | 10.65 ms | 24.9 µs | 0 |
| Vaxcer (KSP) | 237,606 | 0.32 ms | 4.03 ms | 8.37 ms | 25.3 µs | 0 |
| Ktor (Netty) | 224,489 | 0.39 ms | 2.84 ms | 5.40 ms | 31.2 µs | 0 |
| Spring WebFlux | 162,952 | 0.34 ms | 5.40 ms | 11.15 ms | 40.5 µs | 0 |

## JSON (`GET /json`, 128 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 259,940 | 0.29 ms | 3.69 ms | 7.20 ms | 23.9 µs | 0 |
| Vaxcer (KSP) | 198,254 | 0.32 ms | 5.54 ms | 22.95 ms | 27.7 µs | 0 |
| Ktor (Netty) | 40,075 | 2.46 ms | 19.06 ms | 62.33 ms | 237.1 µs | 0 |
| Spring WebFlux | 115,223 | 0.40 ms | 10.21 ms | 22.44 ms | 55.5 µs | 0 |

## Path, query, and JSON (`GET /users/42?q=hello`, 128 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 266,938 | 0.29 ms | 3.61 ms | 6.95 ms | 24.0 µs | 0 |
| Vaxcer (KSP) | 204,209 | 0.36 ms | 4.99 ms | 15.79 ms | 28.9 µs | 0 |
| Ktor (Netty) | 31,028 | 3.08 ms | 22.35 ms | 62.06 ms | 277.2 µs | 0 |
| Spring WebFlux | 145,567 | 0.39 ms | 5.91 ms | 10.74 ms | 50.8 µs | 0 |

## 10 ms suspending delay (`GET /delay`, 1,000 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 92,266 | 10.47 ms | 15.61 ms | 39.89 ms | 49.9 µs | 0 |
| Vaxcer (KSP) | 89,300 | 10.60 ms | 20.30 ms | 51.81 ms | 47.0 µs | 0 |
| Ktor (Netty) | 64,173 | 13.11 ms | 50.99 ms | 85.85 ms | 77.9 µs | 0 |
| Spring WebFlux | 66,969 | 14.85 ms | 20.85 ms | 23.88 ms | 77.6 µs | 0 |

## Startup time and memory

| Framework | Time to first response | RSS after measurement |
|---|---:|---:|
| Vaxcer (reflection) | 1,500 ms | 899 MiB |
| Vaxcer (KSP) | 1,219 ms | 890 MiB |
| Ktor (Netty) | 923 ms | 922 MiB |
| Spring WebFlux | 2,086 ms | 909 MiB |

The runner starts the JVM process and sends `GET /plaintext`. If it does not receive HTTP 200, it waits 50 ms before retrying. Startup time ends when the runner reads the first HTTP 200 status code. It reads RSS after the last load scenario for that application. Single-path runs use the same `/plaintext` startup probe.

## KSP and incremental builds

### Launch order and warm-up

In the four-application run, the reflection application started first. Each Vaxcer JVM handled `/plaintext` and `/json` before `GET /users/42?q=hello`. We then reversed the application order and measured only `GET /users/42?q=hello` in fresh JVMs. The KSP startup log confirmed that all four handlers used generated invokers.

| Run | Application | First response | Query req/s | Query p99 | Server CPU per request |
|---|---|---:|---:|---:|---:|
| All four paths | Reflection | 1,500 ms | 266,938 | 3.61 ms | 24.0 µs |
| All four paths | KSP | 1,219 ms | 204,209 | 4.99 ms | 28.9 µs |
| Query only | KSP | 1,464 ms | 245,804 | 4.08 ms | 23.6 µs |
| Query only | Reflection | 1,526 ms | 244,407 | 3.76 ms | 24.5 µs |

The throughput gap narrowed in the single-path run. Both the launch order and the paths used for warm-up changed, so these runs cannot isolate the effect of KSP.

### Incremental build time

We changed the body of one controller method to measure incremental build time. One build per project populated the compiler caches. We then ran four builds per project and alternated which target ran first. We invoked the Gradle wrapper each time with the Gradle build cache disabled. Wall time includes the Gradle invocation and Kotlin compilation.

| Application | Median incremental build | Min–max |
|---|---:|---:|
| Vaxcer (reflection) | 1,932 ms | 1,415–2,243 ms |
| Vaxcer (KSP) | 1,845.5 ms | 1,718–1,979 ms |

The script used a temporary source directory and separate class output for each project. The ranges overlap. Four builds of this small application do not establish a consistent change in incremental build time with KSP.

To repeat both experiments, first run the Gradle command above to install the runner and download dependencies. Keep `JAVA_HOME` set to JDK 25. The first command below measures the single path with KSP first. The second requires Python 3 and measures incremental builds.

```sh
benchmarks/runner/build/install/runner/bin/runner --targets ksp,vaxcer --path '/users/42?q=hello'
python3 benchmarks/measure-ksp-build.py
```

## Routing cost with a streaming input route

Both runs used the same Vaxcer binary with one extra route, `POST /body-probe`, which received no requests. In `streaming` mode, this route accepts a streaming input body, so the server looks up a route when it receives the request headers. In `buffered` mode, every route buffers its input and the server skips that first lookup. All load went to `GET /users/42?q=hello`. Each run started a new JVM. The following command runs each mode three times in the measured order.

```sh
for mode in streaming buffered buffered streaming streaming buffered; do
    VAXCER_BENCH_PROBE_BODY="$mode" benchmarks/runner/build/install/runner/bin/runner \
        --targets vaxcer --path '/users/42?q=hello'
done
```

| Input mode | Median CPU per request (range) | Median req/s (range) | Range of per-run p99 |
|---|---:|---:|---:|
| `streaming` | 25.8 µs (25.4–31.4) | 229,006 (181,455–235,766) | 4.17–6.03 ms |
| `buffered` | 25.2 µs (25.1–26.7) | 235,412 (213,322–238,211) | 3.93–4.87 ms |

All six runs recorded zero errors. In `buffered` mode, median CPU time per request was 0.6 µs lower and median throughput was higher. The ranges overlap for both metrics, so these runs do not establish a consistent benefit from skipping the first lookup.

## Synchronous calls and `@Blocking`

The server uses two Netty I/O threads. The client schedules 100 fast requests and ten synchronous calls per second. It uses eight persistent connections for the fast requests and two for the synchronous calls. Each synchronous call holds a thread for 50 ms to simulate waiting for an external SDK. Both modes share one JVM and the same connections. Each round has a six-second warm-up and a twelve-second measurement window. The order is direct, `@Blocking`, `@Blocking`, direct.

| Round | Where the synchronous call ran | Fast request p99 | Synchronous call p99 |
|---:|---|---:|---:|
| 1 | Event loop | 46.972 ms | 55.221 ms |
| 2 | Worker thread (`@Blocking`) | 0.747 ms | 55.373 ms |
| 3 | Worker thread (`@Blocking`) | 0.702 ms | 55.001 ms |
| 4 | Event loop | 47.449 ms | 54.573 ms |

These p99 values measure time from the actual send until the complete response body arrives. Each round measured 1,200 fast requests and 120 synchronous calls. All 5,280 requests returned HTTP 200 and the expected body. Moving the synchronous calls off the event loop let fast requests on the same server complete without waiting for those calls.

With Python 3 installed, run the following command. Results go to `benchmarks/mixed/build/results/<UTC>/`. To compare your results with the table, open `rounds.json`, select entries where `phase` is `measure`, and read `fast.sent_to_done_p99_ms` and `slow.sent_to_done_p99_ms`. The fast-request p99 printed to the console is `fast.scheduled_to_done_p99_ms`. It includes the time between the scheduled and actual send. The file `samples.csv` contains one row per request.

```sh
./gradlew :benchmarks:mixed:bench
```

## Heap allocation and GC per HTTP workload {#http-costs}

We measured a server build that included the changes for issues #71–#76. The figures and allocation sites below describe that build. Running the benchmark on another revision can produce different results.

On December 14, 2026, we measured Vaxcer with reflection on Windows 11, an AMD Ryzen 5 7600 and Eclipse Temurin 25.0.5.1+2. The server ran G1 with a 512 MiB heap and two I/O threads. A separate Netty client JVM used four threads on the same machine. We ran this experiment separately from the framework comparison.

Set `JAVA_HOME` to a HotSpot JDK 25 and run the following command from the repository root. In PowerShell, use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew :benchmarks:runner:httpCosts
```

Each path warms up for two seconds and runs for four seconds. Use `-PcostWarmup=5 -PcostDuration=10` to extend both intervals. Under `build/benchmarks/http-costs-<timestamp>/`, open `summary.csv` for the measurements and `environment.txt` for the JVM and timing settings. The runner starts a new server JVM for each of three passes.

| Pass | Server measurements | Output |
|---|---|---|
| `control` | Heap allocation and CPU counters at each window boundary | CSV only |
| `gc` | Same counters plus Java Flight Recorder (JFR) collections and pauses | CSV and `gc.jfr` |
| `profile` | Same as `gc` plus sampled allocation stacks | CSV, `profile.jfr` and one TSV per workload |

### Cost per request

The table shows the `gc` pass. Each keep-alive connection waited for the full response before sending another request. We used 32 connections, except for `/delay`, which used 128. All measured requests returned HTTP 200.

| Workload | req/s | Heap B/req | CPU µs/req | p99 ms | p99.9 ms | Collections | Total pause ms |
|---|---:|---:|---:|---:|---:|---:|---:|
| `GET /plaintext` | 88,830 | 4,410 | 23.26 | 0.72 | 1.09 | 6 | 30.65 |
| `GET /json` | 91,465 | 4,675 | 21.95 | 0.70 | 1.06 | 6 | 19.32 |
| `GET /users/42?q=hello` | 79,012 | 5,371 | 24.87 | 0.88 | 1.32 | 5 | 3.87 |
| `POST /body` | 67,623 | 6,882 | 28.48 | 1.04 | 1.46 | 5 | 3.71 |
| `GET /flow` | 12,801 | 21,151 | 149.84 | 4.23 | 5.67 | 3 | 2.06 |
| `GET /delay` | 10,592 | 5,134 | 37.25 | 13.83 | 14.29 | 0 | 0.00 |

`POST /body` decodes `{"name":"Ada"}`, validates `@NotBlank` with Hibernate Validator and returns the name length. `GET /flow` creates and sends eight 1 KiB byte arrays. `GET /delay` suspends for 10 ms.

- We divided the changes in `ThreadMXBean.getTotalThreadAllocatedBytes()` and `OperatingSystemMXBean.getProcessCpuTime()` by the number of requests sent and completed within the window. These process-wide estimates include other server threads. CPU includes GC. Heap allocation excludes native buffers. The two counter reads and control messages can shift the sample boundaries slightly.
- We counted `jdk.GarbageCollection` events that ended in the window. We summed the portions of `jdk.GCPhasePause` events inside the window. A concurrent collection can have several pauses.

### Latency during large JSON uploads

With 32 connections to `/plaintext`, p99 was 0.71 ms before the uploads and 0.74 ms afterward. Two additional connections sent 2,360 POST requests in four seconds. In that interval, plaintext p99 reached 4.19 ms and p99.9 reached 5.28 ms. Each POST sent a JSON object with a 1 MiB ASCII name to `/body`.

In the `mixed` row, latency and throughput cover only plaintext. The shared process counters cannot separate the two workloads, so the runner leaves both per-request cost fields blank. The mixed window included 140 collections and 83.06 ms of GC pauses.

The plaintext and upload connections shared four event loops in the load generator. Writing a POST body can delay a loop's processing of a plaintext response that has already arrived. The measured plaintext latency includes this wait. The experiment cannot separate the effects of client delays, server-side JSON decoding and GC, and network traffic.

### Allocation sites and profiler overhead

For `GET /json`, CPU time per request was 21.76 µs with counters alone, 21.95 µs with GC recording and 21.73 µs with allocation sampling enabled. Each mode ran once in a different JVM. These differences include run-to-run variation. The control includes the cost of the two counter snapshots.

We set the JFR allocation sampling target to 500 events per second. The TSV files group sample weights by allocated class and the first `org.vaxcer` method on the stack, falling back to the top frame. Weights estimate relative allocation pressure.

In `plaintext.tsv`, `CombinedContext` under `RequestDispatchHandler.dispatch` accounted for 5.03% of the sample weight. In `mixed.tsv`, `char[]` and `byte[]` under `JsonCodecKt.readBody` accounted for 56.05% and 19.77%, respectively. Another 17.16% came from `byte[]` under `RequestDispatchHandler.dispatch`. Use `profile.jfr` to inspect the full recorded stacks.

## JVM and native startup for the same application

This table shows results from December 12, 2026, for `samples/native-check` at [commit `e98be8c`](https://github.com/vaxcer/vaxcer/tree/e98be8c8ea77a5d3fa0c76b71dd51eeb41904deb). We built the sample with Oracle GraalVM 25.0.4 on an Apple M4 Pro running macOS 27.2.1. Both the JVM and native executable used the same KSP-generated definitions, Netty NIO, and their runtime's default heap settings. We launched three fresh processes of each kind. A client polled `GET /health/live` over loopback at 10 ms intervals. Time to first response runs from just before process launch to receipt of the complete first HTTP 200 body. We read RSS immediately afterward.

| Runtime | Median time to first response (range) | Median RSS after first response |
|---|---:|---:|
| JVM | 1,006.9 ms (991.6–1,065.6) | 312.1 MiB |
| Native image | 64.5 ms (62.4–66.7) | 109.8 MiB |

Replace `/path/to/graalvm` with your GraalVM JDK directory. The Python 3 script prints the path to `startup.json`, which contains the results for each process.

```sh
export GRAALVM_HOME="/path/to/graalvm"
JAVA_HOME="$GRAALVM_HOME" ./gradlew :samples:native-check:installDist :samples:native-check:nativeCompile
python3 benchmarks/measure-native-startup.py
```

## Rate limit filter contention

The [rate limiter benchmark](https://github.com/vaxcer/vaxcer/blob/main/benchmarks/rate-limit.md) measures lock contention without HTTP traffic.
