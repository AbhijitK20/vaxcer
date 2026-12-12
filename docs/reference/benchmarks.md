---
description: Vaxcer, Ktor, Spring WebFlux의 처리량, 지연 시간, 요청당 서버 CPU 비교
---

# 벤치마크

2026년 12월 12일에 Vaxcer 1.4.0-SNAPSHOT, Ktor 3.6.2, Spring Boot 4.2.0의 WebFlux를 한 장비에서 차례로 실행했습니다. Vaxcer는 같은 컨트롤러를 리플렉션으로 호출하는 앱과 KSP로 호출 코드를 생성한 앱을 따로 빌드했습니다.

이 측정을 재현하려면 프레임워크와 벤치마크 코드가 들어 있는 커밋 `e98be8c`를 사용하세요.

## 측정 환경과 방법

- Apple M4 Pro(14코어), macOS 27.2.1, JBR 25.0.5.1을 사용했습니다. 서버 JVM의 힙 설정은 `-Xms1g -Xmx1g`이었습니다. 서버와 부하 생성기는 CPU를 공유했습니다.
- Netty 부하 생성기는 스레드 6개를 사용했습니다. 각 keep-alive 연결은 응답을 받으면 다음 요청을 보냈습니다. 각 경로를 5초간 워밍업한 뒤 10초간 측정했습니다.
- Vaxcer와 WebFlux는 어노테이션 컨트롤러를, Ktor는 라우팅 DSL을 사용했습니다. 네 앱 모두 Jackson을 사용했습니다. Ktor는 `ContentNegotiation` 플러그인으로 JSON을 직렬화했습니다.
- 처리량과 지연 시간은 모든 연결 시도가 끝난 뒤 측정합니다. 측정 구간 안에서 요청을 보내고 응답까지 받은 경우만 집계합니다.
- 요청당 서버 CPU는 측정 구간의 서버 프로세스 CPU 시간(사용자 시간, 시스템 시간, GC 포함)을 완료한 요청 수로 나눈 값입니다. 러너는 측정을 시작하기 직전과 끝난 직후에 `ps`를 호출합니다. 이 장비에서 `ps` 호출 자체는 10회 중앙값 2.29ms가 걸려 경계에 수 ms의 오차가 생길 수 있습니다.

12월 4일 표는 연결을 여는 중에 받은 응답도 집계했습니다. 이전 러너는 연결을 열고 닫는 동안의 CPU도 분자에 포함했습니다. 두 집계 기준이 바뀌었으므로 이전 표와 이번 표의 차이로 성능 개선율을 계산할 수 없습니다.

저장소 루트에서 다음 명령으로 네 대상을 측정하고 단일 경로 실험에 쓸 러너를 설치하세요. 기본 비교에서 KSP를 빼려면 `-PbenchArgs`를 생략하세요. 새 보고서는 `build/benchmarks/run-<timestamp>.md`에 저장됩니다.

```sh
./gradlew :benchmarks:runner:installDist :benchmarks:runner:bench \
    '-PbenchArgs=--targets vaxcer,ksp,ktor,spring'
```

## plaintext (`GET /plaintext`, 연결 128)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 166,180 | 0.76 ms | 0.97 ms | 1.81 ms | 18.2 µs | 0 |
| Vaxcer (KSP) | 167,773 | 0.76 ms | 0.97 ms | 1.58 ms | 17.9 µs | 0 |
| Ktor (Netty) | 154,852 | 0.76 ms | 2.57 ms | 5.13 ms | 51.0 µs | 0 |
| Spring WebFlux | 166,953 | 0.77 ms | 0.90 ms | 1.76 ms | 24.4 µs | 0 |

## json (`GET /json`, 연결 128)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 166,655 | 0.77 ms | 0.96 ms | 1.43 ms | 18.6 µs | 0 |
| Vaxcer (KSP) | 167,169 | 0.76 ms | 0.96 ms | 1.51 ms | 18.5 µs | 0 |
| Ktor (Netty) | 38,643 | 0.55 ms | 59.49 ms | 129.00 ms | 302.9 µs | 0 |
| Spring WebFlux | 166,738 | 0.77 ms | 0.86 ms | 1.64 ms | 25.3 µs | 0 |

## path+query+json (`GET /users/42?q=hello`, 연결 128)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 165,717 | 0.77 ms | 0.96 ms | 1.65 ms | 19.1 µs | 0 |
| Vaxcer (KSP) | 166,068 | 0.77 ms | 0.96 ms | 1.59 ms | 19.0 µs | 0 |
| Ktor (Netty) | 38,052 | 0.80 ms | 51.85 ms | 123.00 ms | 304.7 µs | 0 |
| Spring WebFlux | 167,819 | 0.76 ms | 1.02 ms | 2.00 ms | 28.2 µs | 0 |

## delay 10ms (suspend) (`GET /delay`, 연결 1000)

| 프레임워크 | req/s | p50 | p99 | p99.9 | 서버 CPU / 요청 | 오류 |
|---|---:|---:|---:|---:|---:|---:|
| Vaxcer (리플렉션) | 88,866 | 11.30 ms | 11.96 ms | 12.78 ms | 34.9 µs | 0 |
| Vaxcer (KSP) | 78,087 | 12.96 ms | 14.95 ms | 15.90 ms | 36.7 µs | 0 |
| Ktor (Netty) | 78,078 | 12.83 ms | 14.66 ms | 15.27 ms | 34.1 µs | 0 |
| Spring WebFlux | 76,828 | 13.14 ms | 15.27 ms | 33.64 ms | 41.3 µs | 0 |

같은 장비의 JDK 27.0.1.0.2에서 리플렉션 앱의 `/delay`만 새 JVM 두 개로 다시 측정했습니다. p99는 12.82ms와 28.87ms, p99.9는 16.94ms와 77.61ms였습니다. 이 두 실행에서 지연 시간 변동의 원인은 확인하지 못했습니다.

## 기동 시간과 메모리

| 프레임워크 | 첫 응답까지 | 측정 후 RSS |
|---|---:|---:|
| Vaxcer (리플렉션) | 860 ms | 831 MiB |
| Vaxcer (KSP) | 902 ms | 890 MiB |
| Ktor (Netty) | 582 ms | 869 MiB |
| Spring WebFlux | 998 ms | 936 MiB |

러너는 JVM 프로세스를 시작하고 `GET /plaintext`로 기동 여부를 확인합니다. HTTP 200을 받지 못하면 50ms 뒤에 다시 시도합니다. 기동 시간은 첫 HTTP 200 상태 코드를 읽을 때까지이고, RSS는 해당 앱의 마지막 부하 측정이 끝난 뒤에 읽습니다. 단일 경로 실험에서도 기동 확인에는 `/plaintext`를 사용합니다.

## KSP와 증분 빌드

이 앱에서 경로 변수와 쿼리를 읽어 JSON을 반환한 요청의 p99는 리플렉션과 KSP 모두 0.96ms였습니다. 요청당 서버 CPU는 각각 19.1µs와 19.0µs였습니다. 리플렉션 앱을 먼저 띄운 이번 실행에서 첫 응답까지 걸린 시간은 각각 860ms와 902ms였습니다.

KSP 앱을 먼저 띄워 조회 경로 하나만 다시 측정했습니다. KSP 앱의 첫 응답은 1,166ms, p99는 13.05ms, 요청당 CPU는 22.4µs였습니다. 리플렉션 앱은 각각 2,076ms, 3.51ms, 24.0µs였습니다. 전체 비교에서는 같은 JVM이 먼저 평문과 JSON 요청을 처리했지만, 단일 경로 실험은 새 JVM에서 조회 경로만 워밍업했습니다. 실행 순서와 워밍업 이력이 모두 달라 두 실험만으로는 KSP가 기동 시간이나 p99를 얼마나 바꾸는지 분리해 판단하기 어렵습니다. KSP 앱의 기동 로그에서 생성한 호출 코드로 핸들러 4개 모두를 실행하는 설정을 확인했습니다.

컨트롤러 한 개의 메서드 본문만 바꿔 증분 빌드 시간을 측정했습니다. 두 프로젝트를 한 번씩 빌드해 컴파일러 캐시를 채웠습니다. 그다음 대상의 실행 순서를 번갈아 가며 각각 네 번 빌드했습니다. 매번 Gradle 래퍼를 호출했고 Gradle 빌드 캐시는 껐습니다. 측정값에는 Gradle 실행과 Kotlin 컴파일에 걸린 시간이 모두 들어갑니다.

| 앱 | 증분 빌드 중앙값 | 최솟값–최댓값 |
|---|---:|---:|
| Vaxcer (리플렉션) | 873 ms | 761–1,039 ms |
| Vaxcer (KSP) | 840 ms | 772–921 ms |

두 프로젝트는 같은 임시 소스를 사용하고 컴파일 결과는 서로 다른 임시 디렉터리에 썼습니다. 두 방식의 측정 범위가 겹쳤습니다. 이 작은 앱의 네 번 측정으로는 KSP가 증분 빌드 시간을 일정하게 줄이거나 늘린다고 판단하기 어렵습니다.

빌드 시간을 다시 측정하려면 위 Gradle 명령으로 의존성을 받은 뒤 다음 명령을 실행하세요. 두 번째 명령은 JDK 25로 새 JVM을 띄워 KSP 앱부터 같은 조회 경로를 측정합니다. 설치형 러너는 `JAVA_HOME`에 지정한 JDK를 사용합니다.

```sh
python3 benchmarks/measure-ksp-build.py
benchmarks/runner/build/install/runner/bin/runner --targets ksp,vaxcer --path '/users/42?q=hello'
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
| `streaming` | 19.8 µs (19.6–19.8) | 165,983 (165,746–166,304) | 0.95–0.97 ms |
| `buffered` | 19.6 µs (19.5–21.1) | 166,133 (141,610–166,223) | 0.95–6.94 ms |

여섯 번 모두 HTTP 오류는 0건이었습니다. 첫 탐색을 생략했을 때 요청당 CPU 중앙값은 0.2µs 낮았지만 두 모드의 범위가 겹쳤습니다. 마지막 `buffered` 실행에서 처리량과 p99가 크게 달라져 이 표만으로 일관된 성능 개선을 확인하기 어렵습니다.

## 동기 호출과 `@Blocking`

서버는 Netty I/O 스레드 2개를 사용합니다. 클라이언트는 초당 빠른 조회 100건과 동기 호출 10건을 보내도록 예약합니다. 조회에는 영속 연결 8개를, 동기 호출에는 연결 2개를 사용합니다. 동기 호출은 50ms 동안 스레드를 점유해 외부 SDK 대기를 모사합니다. 두 방식이 같은 JVM과 연결을 사용합니다. 직접 호출, `@Blocking`, `@Blocking`, 직접 호출 순서로 각각 6초간 워밍업하고 12초간 측정합니다.

| 실행 순서 | 동기 호출 실행 위치 | 빠른 조회 p99 | 동기 호출 p99 |
|---:|---|---:|---:|
| 1 | 이벤트 루프 | 52.920 ms | 60.944 ms |
| 2 | 워커 스레드 (`@Blocking`) | 1.730 ms | 57.719 ms |
| 3 | 워커 스레드 (`@Blocking`) | 3.125 ms | 57.916 ms |
| 4 | 이벤트 루프 | 52.274 ms | 56.625 ms |

표는 실제 요청 발송부터 응답 본문을 다 받을 때까지의 p99입니다. 한 라운드에서 조회 1,200건과 동기 호출 120건을 측정했습니다. 총 5,280건 모두 HTTP 200과 예상 본문을 반환했습니다. 동기 호출을 이벤트 루프 밖에서 실행하면 같은 서버의 빠른 조회가 50ms 대기를 피할 수 있었습니다.

Python 3을 설치한 뒤 다음 명령을 실행하세요. 결과는 `benchmarks/mixed/build/results/<UTC>/`에 저장됩니다. 표와 비교하려면 `rounds.json`에서 `phase`가 `measure`인 항목의 `fast.sent_to_done_p99_ms`와 `slow.sent_to_done_p99_ms`를 확인하세요. 콘솔에 표시되는 빠른 조회 p99는 `fast.scheduled_to_done_p99_ms`로, 클라이언트에 예약된 시각부터 실제 발송까지의 대기도 포함합니다. 요청별 기록은 `samples.csv`에 있습니다.

```sh
./gradlew :benchmarks:mixed:bench
```

## 같은 앱을 JVM과 네이티브 이미지로 기동하기

macOS에서 `samples/native-check`를 Oracle GraalVM 25.0.4로 빌드했습니다. JVM과 네이티브 실행 파일은 같은 KSP 생성 정의, Netty NIO, 각 런타임의 기본 힙을 사용했습니다. 각각 새 프로세스를 세 번 시작했습니다. 루프백에서 10ms 간격으로 `GET /health/live`를 시도했습니다. 프로세스 실행 직전부터 첫 HTTP 200 본문을 모두 받을 때까지 시간을 재고, 직후에 RSS를 읽었습니다.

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
