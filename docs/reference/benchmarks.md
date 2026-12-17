---
description: Vaxcer, Ktor, Spring WebFlux의 처리량, 지연 시간, 요청당 서버 CPU 비교
---

# 벤치마크

2026년 12월 13일에 Vaxcer 1.5.0-SNAPSHOT, Ktor 3.6.2, Spring Boot 4.2.0의 WebFlux를 한 장비에서 차례로 실행했습니다. Vaxcer는 같은 컨트롤러를 리플렉션으로 호출하는 앱과 KSP로 호출 코드를 생성한 앱을 따로 빌드했습니다.

측정에는 [커밋 `c20fe04`](https://github.com/vaxcer/vaxcer/tree/c20fe043e3a0e7ed9679f36c731c9ea9eaa33d2e)를 사용했습니다. [12월 12일 결과](https://github.com/vaxcer/vaxcer/blob/47432d9600b6940a53cf59ffad204987d9d805ab/docs/reference/benchmarks.md)는 Apple M4 Pro와 macOS에서 측정했습니다. 장비와 운영체제가 달라 두 표의 차이로 버전별 성능 개선율을 계산할 수 없습니다.

[HTTP 요청당 힙 할당량과 GC](#http-costs)에서 Vaxcer의 경로별 처리 비용을 확인하세요.

## 측정 환경과 방법

- AMD Ryzen 5 7600(6코어 12스레드), WSL 2의 Ubuntu 24.04.5 LTS, Eclipse Temurin 25.0.5.1+2를 사용했습니다. 서버 JVM의 힙 설정은 `-Xms1g -Xmx1g`이었습니다. 서버와 부하 생성기는 CPU를 공유했습니다.
- 앱마다 새 JVM을 시작하고 네 경로를 표 순서대로 한 번씩 측정했습니다. 각 경로를 5초간 워밍업한 뒤 10초간 측정했습니다. Netty 부하 생성기는 스레드 6개를 사용했습니다. 각 keep-alive 연결은 응답을 받으면 다음 요청을 보냈습니다.
- Vaxcer와 WebFlux는 어노테이션 컨트롤러를, Ktor는 라우팅 DSL을 사용했습니다. 네 앱 모두 Jackson을 사용했습니다. Ktor는 `ContentNegotiation` 플러그인으로 JSON을 직렬화했습니다.
- 모든 연결 시도가 끝난 뒤 측정을 시작했습니다. 처리량과 지연 시간에는 측정 구간 안에서 요청을 보내고 응답까지 받은 경우만 포함했습니다. 오류 수에는 연결 실패, 예외, HTTP 200 이외의 응답이 포함됩니다. 이 비교에서는 응답 본문을 검증하지 않았습니다.
- 요청당 서버 CPU는 측정 구간의 서버 프로세스 CPU 시간(사용자 시간, 시스템 시간, GC 포함)을 완료한 요청 수로 나눈 값입니다. 이 환경에서 `ps -o time=`은 누적 CPU 시간을 정수 초로 표시합니다. 100만 건을 처리했다면 CPU 시간 1초는 요청당 1µs에 해당합니다.

`GET /users/42?q=hello`는 경로 변수와 쿼리를 읽고 JSON을 반환합니다. 데이터베이스를 조회하지 않으므로 이 결과로 SQL 행 매핑 비용을 판단할 수 없습니다.

`JAVA_HOME`을 JDK 25로 설정하고 저장소 루트에서 다음 명령을 실행하세요. 네 앱을 측정하고 단일 경로 실험에 쓸 러너를 설치합니다. KSP를 제외하려면 `-PbenchArgs`를 생략하세요. 보고서는 `build/benchmarks/run-<timestamp>.md`에 저장됩니다. Linux에서 보고서의 CPU 모델 자리에 `sysctl` 오류가 표시되면 `lscpu`로 모델을 확인하세요.

```sh
./gradlew :benchmarks:runner:installDist :benchmarks:runner:bench \
    '-PbenchArgs=--targets vaxcer,ksp,ktor,spring'
```

## plaintext (`GET /plaintext`, 연결 128)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 241,288 | 0.28 ms | 4.51 ms | 10.65 ms | 24.9 µs | 0 |
| Vaxcer (KSP) | 237,606 | 0.32 ms | 4.03 ms | 8.37 ms | 25.3 µs | 0 |
| Ktor (Netty) | 224,489 | 0.39 ms | 2.84 ms | 5.40 ms | 31.2 µs | 0 |
| Spring WebFlux | 162,952 | 0.34 ms | 5.40 ms | 11.15 ms | 40.5 µs | 0 |

## json (`GET /json`, 연결 128)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 259,940 | 0.29 ms | 3.69 ms | 7.20 ms | 23.9 µs | 0 |
| Vaxcer (KSP) | 198,254 | 0.32 ms | 5.54 ms | 22.95 ms | 27.7 µs | 0 |
| Ktor (Netty) | 40,075 | 2.46 ms | 19.06 ms | 62.33 ms | 237.1 µs | 0 |
| Spring WebFlux | 115,223 | 0.40 ms | 10.21 ms | 22.44 ms | 55.5 µs | 0 |

## path+query+json (`GET /users/42?q=hello`, 연결 128)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 266,938 | 0.29 ms | 3.61 ms | 6.95 ms | 24.0 µs | 0 |
| Vaxcer (KSP) | 204,209 | 0.36 ms | 4.99 ms | 15.79 ms | 28.9 µs | 0 |
| Ktor (Netty) | 31,028 | 3.08 ms | 22.35 ms | 62.06 ms | 277.2 µs | 0 |
| Spring WebFlux | 145,567 | 0.39 ms | 5.91 ms | 10.74 ms | 50.8 µs | 0 |

## delay 10ms (suspend) (`GET /delay`, 연결 1000)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 92,266 | 10.47 ms | 15.61 ms | 39.89 ms | 49.9 µs | 0 |
| Vaxcer (KSP) | 89,300 | 10.60 ms | 20.30 ms | 51.81 ms | 47.0 µs | 0 |
| Ktor (Netty) | 64,173 | 13.11 ms | 50.99 ms | 85.85 ms | 77.9 µs | 0 |
| Spring WebFlux | 66,969 | 14.85 ms | 20.85 ms | 23.88 ms | 77.6 µs | 0 |

## 기동 시간과 메모리

| 프레임워크 | 첫 응답까지 | 측정 후 RSS |
|---|---:|---:|
| Vaxcer (리플렉션) | 1,500 ms | 899 MiB |
| Vaxcer (KSP) | 1,219 ms | 890 MiB |
| Ktor (Netty) | 923 ms | 922 MiB |
| Spring WebFlux | 2,086 ms | 909 MiB |

러너는 JVM 프로세스를 시작하고 `GET /plaintext`로 기동 여부를 확인합니다. HTTP 200을 받지 못하면 50ms 뒤에 다시 시도합니다. 기동 시간은 첫 HTTP 200 상태 코드를 읽을 때까지이고, RSS는 해당 앱의 마지막 부하 측정이 끝난 뒤에 읽습니다. 단일 경로 실험에서도 기동 확인에는 `/plaintext`를 사용합니다.

## KSP와 증분 빌드

### 실행 순서와 워밍업에 따른 차이

네 앱을 비교할 때는 리플렉션 앱을 먼저 실행했습니다. 두 Vaxcer 앱 모두 `/plaintext`와 `/json`을 처리한 뒤 `GET /users/42?q=hello`를 처리했습니다. 두 번째 실험에서는 앱마다 새 JVM을 시작했습니다. KSP 앱부터 `GET /users/42?q=hello`만 측정했습니다. KSP 앱의 기동 로그에서 핸들러 4개가 모두 생성된 호출 코드를 사용하는 것을 확인했습니다.

| 실행 조건 | 앱 | 첫 응답까지 | 조회 req/s | 조회 p99 | 요청당 서버 CPU |
|---|---|---:|---:|---:|---:|
| 네 경로 | 리플렉션 | 1,500 ms | 266,938 | 3.61 ms | 24.0 µs |
| 네 경로 | KSP | 1,219 ms | 204,209 | 4.99 ms | 28.9 µs |
| 조회 경로만 | KSP | 1,464 ms | 245,804 | 4.08 ms | 23.6 µs |
| 조회 경로만 | 리플렉션 | 1,526 ms | 244,407 | 3.76 ms | 24.5 µs |

조회 경로만 측정했을 때 두 앱의 처리량 차이가 줄었습니다. 앱 실행 순서와 워밍업에 사용한 경로가 모두 달라 KSP만의 영향을 구분하기는 어렵습니다.

### 증분 빌드 시간

컨트롤러 한 개의 메서드 본문만 바꿔 증분 빌드 시간을 측정했습니다. 두 프로젝트를 한 번씩 빌드해 컴파일러 캐시를 채웠습니다. 그다음 대상의 실행 순서를 번갈아 가며 각각 네 번 빌드했습니다. 매번 Gradle 래퍼를 호출했고 Gradle 빌드 캐시는 껐습니다. 측정값에는 Gradle 실행과 Kotlin 컴파일에 걸린 시간이 모두 들어갑니다.

| 앱 | 증분 빌드 중앙값 | 최솟값–최댓값 |
|---|---:|---:|
| Vaxcer (리플렉션) | 1,932 ms | 1,415–2,243 ms |
| Vaxcer (KSP) | 1,845.5 ms | 1,718–1,979 ms |

두 프로젝트는 같은 임시 소스를 사용하고 컴파일 결과는 서로 다른 임시 디렉터리에 썼습니다. 두 방식의 측정 범위가 겹쳤습니다. 이 작은 앱의 측정값만으로는 KSP가 증분 빌드 시간을 일정하게 줄이거나 늘린다고 판단하기 어렵습니다.

두 실험을 재현하려면 위 Gradle 명령으로 러너를 설치하고 의존성을 받으세요. `JAVA_HOME`은 JDK 25로 유지하세요. 첫 번째 명령은 KSP 앱부터 조회 경로 하나만 측정합니다. 두 번째 명령은 Python 3으로 증분 빌드 시간을 측정합니다.

```sh
benchmarks/runner/build/install/runner/bin/runner --targets ksp,vaxcer --path '/users/42?q=hello'
python3 benchmarks/measure-ksp-build.py
```

## 스트리밍 입력 라우트의 라우팅 비용

같은 Vaxcer 바이너리에 요청을 보내지 않는 `POST /body-probe` 라우트 하나를 등록했습니다. `streaming` 모드에서는 이 라우트가 입력을 스트리밍하므로 서버가 요청 헤더를 받을 때 라우터를 탐색합니다. `buffered` 모드에서는 모든 라우트가 입력을 버퍼링하므로 첫 탐색을 생략합니다. 두 모드 모두 `GET /users/42?q=hello`만 호출했습니다. 각 실행은 새 JVM에서 시작합니다. 다음 명령은 측정에 사용한 순서대로 모드를 세 번씩 실행합니다.

```sh
for mode in streaming buffered buffered streaming streaming buffered; do
    VAXCER_BENCH_PROBE_BODY="$mode" benchmarks/runner/build/install/runner/bin/runner \
        --targets vaxcer --path '/users/42?q=hello'
done
```

| 입력 모드 | 요청당 CPU 중앙값 (범위) | req/s 중앙값 (범위) | 실행별 p99 범위 |
|---|---:|---:|---:|
| `streaming` | 25.8 µs (25.4–31.4) | 229,006 (181,455–235,766) | 4.17–6.03 ms |
| `buffered` | 25.2 µs (25.1–26.7) | 235,412 (213,322–238,211) | 3.93–4.87 ms |

여섯 번 모두 오류는 0건이었습니다. `buffered` 모드에서 요청당 CPU 중앙값은 0.6µs 낮았고 처리량 중앙값은 높았습니다. 두 지표 모두 측정 범위가 겹쳐 첫 탐색을 생략했을 때 일관된 성능 개선이 있는지는 판단하기 어렵습니다.

## 동기 호출과 `@Blocking`

서버는 Netty I/O 스레드 2개를 사용합니다. 클라이언트는 초당 빠른 조회 100건과 동기 호출 10건을 보내도록 예약합니다. 조회에는 영속 연결 8개를, 동기 호출에는 연결 2개를 사용합니다. 동기 호출은 50ms 동안 스레드를 점유해 외부 SDK 대기를 모사합니다. 두 방식이 같은 JVM과 연결을 사용합니다. 직접 호출, `@Blocking`, `@Blocking`, 직접 호출 순서로 각각 6초간 워밍업하고 12초간 측정합니다.

| 실행 순서 | 동기 호출 실행 위치 | 빠른 조회 p99 | 동기 호출 p99 |
|---:|---|---:|---:|
| 1 | 이벤트 루프 | 46.972 ms | 55.221 ms |
| 2 | 워커 스레드 (`@Blocking`) | 0.747 ms | 55.373 ms |
| 3 | 워커 스레드 (`@Blocking`) | 0.702 ms | 55.001 ms |
| 4 | 이벤트 루프 | 47.449 ms | 54.573 ms |

표는 실제 요청 발송부터 응답 본문을 다 받을 때까지의 p99입니다. 한 라운드에서 조회 1,200건과 동기 호출 120건을 측정했습니다. 총 5,280건 모두 HTTP 200과 예상 본문을 반환했습니다. 동기 호출을 이벤트 루프 밖에서 실행하면 같은 서버의 빠른 조회가 50ms 대기를 피할 수 있었습니다.

Python 3을 설치한 뒤 다음 명령을 실행하세요. 결과는 `benchmarks/mixed/build/results/<UTC>/`에 저장됩니다. 표와 비교하려면 `rounds.json`에서 `phase`가 `measure`인 항목의 `fast.sent_to_done_p99_ms`와 `slow.sent_to_done_p99_ms`를 확인하세요. 콘솔에 표시되는 빠른 조회 p99는 `fast.scheduled_to_done_p99_ms`로, 클라이언트에 예약된 시각부터 실제 발송까지의 대기도 포함합니다. 요청별 기록은 `samples.csv`에 있습니다.

```sh
./gradlew :benchmarks:mixed:bench
```

## Vaxcer HTTP 요청당 힙 할당량과 GC {#http-costs}

이슈 #71~#76의 변경 사항을 적용한 서버에서 측정했습니다. 아래 수치와 객체 할당 지점은 이 빌드의 결과입니다. 다른 커밋에서 실행하면 결과가 달라질 수 있습니다.

2026년 12월 14일에 Windows 11, AMD Ryzen 5 7600, Eclipse Temurin 25.0.5.1+2에서 리플렉션을 사용하는 Vaxcer 앱을 측정했습니다. 서버는 G1과 512MiB 힙, I/O 스레드 2개를 사용했습니다. Netty 클라이언트는 같은 장비의 별도 JVM에서 스레드 4개로 실행했습니다. 위의 프레임워크 비교와는 별도로 측정했습니다.

`JAVA_HOME`을 HotSpot JDK 25로 설정하고 저장소 루트에서 다음 명령을 실행하세요. PowerShell에서는 `./gradlew` 대신 `.\gradlew.bat`을 사용하세요.

```sh
./gradlew :benchmarks:runner:httpCosts
```

각 경로를 2초간 워밍업하고 4초간 측정합니다. 두 구간을 늘리려면 `-PcostWarmup=5 -PcostDuration=10`을 추가하세요. `build/benchmarks/http-costs-<timestamp>/`에서 `summary.csv`로 결과를, `environment.txt`로 JVM 정보와 측정 시간을 확인하세요. 러너는 단계마다 새 서버 JVM을 시작합니다.

| 단계 | 서버에서 측정하는 항목 | 결과 파일 |
|---|---|---|
| `control` | 측정 시작과 종료 시점의 누적 힙 할당량과 CPU 시간 | CSV |
| `gc` | `control` 항목과 Java Flight Recorder(JFR)로 기록한 GC 횟수와 일시 정지 시간 | CSV, `gc.jfr` |
| `profile` | `gc` 항목과 객체 할당 시점의 호출 스택 표본 | CSV, `profile.jfr`, 경로별 TSV |

### 요청당 처리 비용

다음 표는 `gc` 단계의 결과입니다. 각 keep-alive 연결은 응답 본문을 모두 받은 뒤 다음 요청을 보냈습니다. 연결은 `/delay`에 128개, 나머지 경로에 32개를 사용했습니다. 측정한 요청은 모두 HTTP 200을 반환했습니다.

| 경로 | 초당 요청 수 | 힙 할당량(B/건) | CPU(µs/건) | p99(ms) | p99.9(ms) | GC 횟수 | 총 일시 정지 시간(ms) |
|---|---:|---:|---:|---:|---:|---:|---:|
| `GET /plaintext` | 88,830 | 4,410 | 23.26 | 0.72 | 1.09 | 6 | 30.65 |
| `GET /json` | 91,465 | 4,675 | 21.95 | 0.70 | 1.06 | 6 | 19.32 |
| `GET /users/42?q=hello` | 79,012 | 5,371 | 24.87 | 0.88 | 1.32 | 5 | 3.87 |
| `POST /body` | 67,623 | 6,882 | 28.48 | 1.04 | 1.46 | 5 | 3.71 |
| `GET /flow` | 12,801 | 21,151 | 149.84 | 4.23 | 5.67 | 3 | 2.06 |
| `GET /delay` | 10,592 | 5,134 | 37.25 | 13.83 | 14.29 | 0 | 0.00 |

`POST /body`는 `{"name":"Ada"}`를 역직렬화하고 Hibernate Validator로 `@NotBlank` 조건을 확인한 뒤 이름 길이를 반환합니다. `GET /flow`는 1KiB 바이트 배열을 8개 만들어 차례로 전송합니다. `GET /delay`는 코루틴을 10ms 동안 중단합니다.

- `ThreadMXBean.getTotalThreadAllocatedBytes()`와 `OperatingSystemMXBean.getProcessCpuTime()`의 증가량을 측정 구간 안에 보내고 응답까지 받은 요청 수로 나눴습니다. 서버의 다른 스레드가 사용한 자원도 포함합니다. CPU 시간은 GC를 포함하고 힙 할당량은 네이티브 버퍼를 제외합니다. 카운터를 읽고 제어 메시지를 주고받는 동안 측정 시점에 약간의 차이가 생길 수 있습니다.
- 측정 구간 안에 끝난 `jdk.GarbageCollection` 이벤트를 셌습니다. `jdk.GCPhasePause` 이벤트는 측정 구간과 겹치는 시간만 합산했습니다. 동시 GC 한 번에도 여러 차례 일시 정지가 발생할 수 있습니다.

### 대용량 JSON 전송 중 다른 요청의 지연 시간

연결 32개로 `/plaintext`를 호출했을 때 p99는 업로드 전 0.71ms, 업로드 후 0.74ms였습니다. 연결 2개로 4초 동안 `/body`에 POST 요청 2,360건을 추가로 보냈습니다. 이때 조회 p99는 4.19ms, p99.9는 5.28ms였습니다. 각 POST 요청의 JSON 객체에는 ASCII 문자로 채운 1MiB 크기의 이름을 넣었습니다.

`mixed` 행의 지연 시간과 처리량은 조회 요청만 집계합니다. 프로세스 전체의 카운터로는 두 경로의 비용을 분리할 수 없어 요청당 비용 두 칸은 비워 둡니다. 동시 전송 구간에 GC가 140번 발생했고 일시 정지 시간은 총 83.06ms였습니다.

부하 생성기에서 조회 연결과 업로드 연결은 이벤트 루프 4개를 공유했습니다. 이벤트 루프가 POST 본문을 쓰는 동안 이미 도착한 조회 응답을 늦게 읽을 수 있습니다. 조회 지연 시간에는 이 대기도 포함됩니다. 이 실험만으로는 클라이언트의 대기, 서버의 JSON 역직렬화와 GC, 네트워크 전송이 각각 지연에 미친 영향을 구분할 수 없습니다.

### 주요 할당 지점과 측정 도구의 영향

`GET /json`의 요청당 CPU 시간은 카운터만 읽었을 때 21.76µs, GC를 기록했을 때 21.95µs, 객체 할당 표본도 수집했을 때 21.73µs였습니다. 단계마다 다른 JVM에서 한 번씩 측정했으므로 실행 간 편차도 포함됩니다. `control`에도 카운터를 두 번 읽는 비용이 포함됩니다.

JFR의 객체 할당 표본 수집 목표를 초당 500건으로 설정했습니다. TSV 파일은 할당한 객체의 클래스와 호출 스택에서 처음 나타나는 `org.vaxcer` 메서드별로 표본 가중치를 합산합니다. 해당 메서드가 없으면 최상단 프레임을 사용합니다. 가중치는 상대적인 할당 비중을 추정하는 데 사용하세요.

`plaintext.tsv`에서 `RequestDispatchHandler.dispatch` 경로의 `CombinedContext`가 전체 표본 가중치의 5.03%를 차지했습니다. `mixed.tsv`에서 `JsonCodecKt.readBody` 경로의 `char[]`와 `byte[]`가 각각 56.05%, 19.77%를 차지했습니다. `RequestDispatchHandler.dispatch` 경로의 `byte[]`는 17.16%였습니다. 호출 스택은 `profile.jfr`에서 확인할 수 있습니다.

## 같은 앱을 JVM과 네이티브 이미지로 기동하기

이 표는 2026년 12월 12일에 [커밋 `e98be8c`](https://github.com/vaxcer/vaxcer/tree/e98be8c8ea77a5d3fa0c76b71dd51eeb41904deb)의 `samples/native-check`로 측정한 결과입니다. Apple M4 Pro와 macOS 27.2.1에서 Oracle GraalVM 25.0.4로 빌드했습니다. JVM과 네이티브 실행 파일은 같은 KSP 생성 정의, Netty NIO, 각 런타임의 기본 힙을 사용했습니다. 각각 새 프로세스를 세 번 시작했습니다. 루프백에서 10ms 간격으로 `GET /health/live`를 시도했습니다. 프로세스 실행 직전부터 첫 HTTP 200 본문을 모두 받을 때까지 시간을 재고, 직후에 RSS를 읽었습니다.

| 실행 방식 | 첫 응답 중앙값 (범위) | 첫 응답 직후 RSS 중앙값 |
|---|---:|---:|
| JVM | 1,006.9 ms (991.6–1,065.6) | 312.1 MiB |
| 네이티브 이미지 | 64.5 ms (62.4–66.7) | 109.8 MiB |

다음 명령에서 `/path/to/graalvm`을 GraalVM JDK 경로로 바꾸세요. Python 3 스크립트는 각 프로세스의 결과를 기록한 `startup.json` 경로를 출력합니다.

```sh
export GRAALVM_HOME="/path/to/graalvm"
JAVA_HOME="$GRAALVM_HOME" ./gradlew :samples:native-check:installDist :samples:native-check:nativeCompile
python3 benchmarks/measure-native-startup.py
```

## 요청 제한 필터의 락 경합

[요청 제한 필터 벤치마크](https://github.com/vaxcer/vaxcer/blob/main/benchmarks/rate-limit.md)에서는 HTTP 전송을 제외하고 락 경합을 측정했습니다.
