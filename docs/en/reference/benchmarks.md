---
description: HTTP throughput, latency, and server CPU per request for Vaxcer, Ktor, and Spring WebFlux
---

# Benchmarks

On December 12, 2026, we ran Vaxcer 1.4.0-SNAPSHOT, Ktor 3.6.2, and Spring WebFlux with Spring Boot 4.2.0 in sequence on one machine. The two Vaxcer applications used the same controller source. One used reflection. The other used KSP to generate controller calls.

To repeat these measurements, use commit `e98be8c` for the framework and benchmark code.

## Environment and method

- Apple M4 Pro (14 cores), macOS 27.2.1, JBR 25.0.5.1. Each server used `-Xms1g -Xmx1g`. The server and load generator shared the CPU.
- The Netty load generator used six threads. Each keep-alive connection sent its next request after receiving a response. Each scenario had a five-second warm-up and a ten-second measurement window.
- Vaxcer and WebFlux used annotated controllers. Ktor used its routing DSL. All four applications used Jackson. Ktor serialized JSON through its `ContentNegotiation` plugin.
- Throughput and latency measurement starts after all connection attempts finish. The runner counts requests sent and completed within the measurement window.
- Server CPU per request is the change in process CPU time (user and system time, including GC) divided by the completed request count. The runner calls `ps` just before and just after the window. A `ps` call took a median of 2.29 ms over ten samples on this machine, so the CPU sampling boundaries can differ from the request timing boundaries by a few milliseconds.

The December 4 tables included responses received while connections were opening. Earlier runners also included the CPU used to open and close connections. Both counts have changed. A percentage difference from the December 4 tables would mix the change in measurement with any change in performance.

Run these commands from the repository root to measure all four targets and install the runner for the single-path experiments. To use the default three targets, omit `-PbenchArgs`. Each report is saved to `build/benchmarks/run-<timestamp>.md`.

```sh
./gradlew :benchmarks:runner:installDist :benchmarks:runner:bench \
    '-PbenchArgs=--targets vaxcer,ksp,ktor,spring'
```

## Plaintext (`GET /plaintext`, 128 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 166,180 | 0.76 ms | 0.97 ms | 1.81 ms | 18.2 µs | 0 |
| Vaxcer (KSP) | 167,773 | 0.76 ms | 0.97 ms | 1.58 ms | 17.9 µs | 0 |
| Ktor (Netty) | 154,852 | 0.76 ms | 2.57 ms | 5.13 ms | 51.0 µs | 0 |
| Spring WebFlux | 166,953 | 0.77 ms | 0.90 ms | 1.76 ms | 24.4 µs | 0 |

## JSON (`GET /json`, 128 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 166,655 | 0.77 ms | 0.96 ms | 1.43 ms | 18.6 µs | 0 |
| Vaxcer (KSP) | 167,169 | 0.76 ms | 0.96 ms | 1.51 ms | 18.5 µs | 0 |
| Ktor (Netty) | 38,643 | 0.55 ms | 59.49 ms | 129.00 ms | 302.9 µs | 0 |
| Spring WebFlux | 166,738 | 0.77 ms | 0.86 ms | 1.64 ms | 25.3 µs | 0 |

## Path, query, and JSON (`GET /users/42?q=hello`, 128 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 165,717 | 0.77 ms | 0.96 ms | 1.65 ms | 19.1 µs | 0 |
| Vaxcer (KSP) | 166,068 | 0.77 ms | 0.96 ms | 1.59 ms | 19.0 µs | 0 |
| Ktor (Netty) | 38,052 | 0.80 ms | 51.85 ms | 123.00 ms | 304.7 µs | 0 |
| Spring WebFlux | 167,819 | 0.76 ms | 1.02 ms | 2.00 ms | 28.2 µs | 0 |

## 10 ms suspending delay (`GET /delay`, 1,000 connections)

| Framework | req/s | p50 | p99 | p99.9 | Server CPU per request | Errors |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (reflection) | 88,866 | 11.30 ms | 11.96 ms | 12.78 ms | 34.9 µs | 0 |
| Vaxcer (KSP) | 78,087 | 12.96 ms | 14.95 ms | 15.90 ms | 36.7 µs | 0 |
| Ktor (Netty) | 78,078 | 12.83 ms | 14.66 ms | 15.27 ms | 34.1 µs | 0 |
| Spring WebFlux | 76,828 | 13.14 ms | 15.27 ms | 33.64 ms | 41.3 µs | 0 |

We repeated only `/delay` with the reflection application in two fresh JVMs on JDK 27.0.1.0.2 on the same machine. The p99 values were 12.82 and 28.87 ms. The p99.9 values were 16.94 and 77.61 ms. These runs did not identify the cause of the variation.

## Startup time and memory

| Framework | Time to first response | RSS after measurement |
|---|---:|---:|
| Vaxcer (reflection) | 860 ms | 831 MiB |
| Vaxcer (KSP) | 902 ms | 890 MiB |
| Ktor (Netty) | 582 ms | 869 MiB |
| Spring WebFlux | 998 ms | 936 MiB |

The runner starts the JVM process and sends `GET /plaintext`. If it does not receive HTTP 200, it waits 50 ms before retrying. Startup time ends when the runner reads the first HTTP 200 status code. It reads RSS after the last load scenario for that application. Single-path runs use the same `/plaintext` startup probe.

## KSP and incremental builds

For the GET request with path and query parameters and a JSON response, both Vaxcer applications recorded a p99 of 0.96 ms. Server CPU per request was 19.1 µs with reflection and 19.0 µs with KSP. With the reflection application running first, time to first response was 860 ms with reflection and 902 ms with KSP.

We also started the KSP application first and measured only this GET path. With KSP, the first response took 1,166 ms, p99 was 13.05 ms, and CPU per request was 22.4 µs. With reflection, the figures were 2,076 ms, 3.51 ms, and 24.0 µs. In the full comparison, each JVM handled plaintext and JSON requests before this scenario. The single-path run warmed up only this path in a fresh JVM. Both order and warm-up history changed, so the two runs cannot isolate a KSP startup or p99 advantage. The KSP startup log confirmed that all four handlers used generated invokers.

We changed the body of one controller method to measure incremental build time. One build per project populated the compiler caches. We then ran four builds per project and alternated which target ran first. We invoked the Gradle wrapper each time with the Gradle build cache disabled. Wall time includes the Gradle invocation and Kotlin compilation.

| Application | Median incremental build | Min–max |
|---|---:|---:|
| Vaxcer (reflection) | 873 ms | 761–1,039 ms |
| Vaxcer (KSP) | 840 ms | 772–921 ms |

The script used a temporary source directory and separate class output for each project. The ranges overlap. Four builds of this small application do not establish a consistent change in incremental build time with KSP.

After the Gradle command above downloads the dependencies, run the following commands to repeat the build measurement and measure startup and the same GET path with KSP first. Set `JAVA_HOME` to JDK 25 for the installed runner.

```sh
python3 benchmarks/measure-ksp-build.py
benchmarks/runner/build/install/runner/bin/runner --targets ksp,vaxcer --path '/users/42?q=hello'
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
| `streaming` | 19.8 µs (19.6–19.8) | 165,983 (165,746–166,304) | 0.95–0.97 ms |
| `buffered` | 19.6 µs (19.5–21.1) | 166,133 (141,610–166,223) | 0.95–6.94 ms |

All six runs recorded zero HTTP errors. Skipping the first lookup reduced median CPU per request by 0.2 µs in this sample. The ranges overlap. The last `buffered` run had lower throughput and a higher p99, so these runs do not establish a consistent performance gain.

## Synchronous calls and `@Blocking`

The server uses two Netty I/O threads. The client schedules 100 fast requests and ten synchronous calls per second. It uses eight persistent connections for the fast requests and two for the synchronous calls. Each synchronous call holds a thread for 50 ms to simulate waiting for an external SDK. Both modes share one JVM and the same connections. Each round has a six-second warm-up and a twelve-second measurement window. The order is direct, `@Blocking`, `@Blocking`, direct.

| Round | Where the synchronous call ran | Fast request p99 | Synchronous call p99 |
|---:|---|---:|---:|
| 1 | Event loop | 52.920 ms | 60.944 ms |
| 2 | Worker thread (`@Blocking`) | 1.730 ms | 57.719 ms |
| 3 | Worker thread (`@Blocking`) | 3.125 ms | 57.916 ms |
| 4 | Event loop | 52.274 ms | 56.625 ms |

These p99 values measure time from the actual send until the complete response body arrives. Each round measured 1,200 fast requests and 120 synchronous calls. All 5,280 requests returned HTTP 200 and the expected body. Moving the synchronous calls off the event loop let fast requests on the same server complete without waiting for those calls.

With Python 3 installed, run the following command. Results go to `benchmarks/mixed/build/results/<UTC>/`. To compare your results with the table, open `rounds.json`, select entries where `phase` is `measure`, and read `fast.sent_to_done_p99_ms` and `slow.sent_to_done_p99_ms`. The fast-request p99 printed to the console is `fast.scheduled_to_done_p99_ms`. It includes the time between the scheduled and actual send. The file `samples.csv` contains one row per request.

```sh
./gradlew :benchmarks:mixed:bench
```

## JVM and native startup for the same application

We built `samples/native-check` with Oracle GraalVM 25.0.4 on macOS. Both the JVM and native executable used the same KSP-generated definitions, Netty NIO, and their runtime's default heap settings. We launched three fresh processes of each kind. A client polled `GET /health/live` over loopback at 10 ms intervals. Time to first response runs from just before process launch to receipt of the complete first HTTP 200 body. We read RSS immediately afterward.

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
