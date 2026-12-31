---
description: 이벤트 루프에서 요청을 처리하는 방식과 블로킹 코드를 분리하는 방법
---

# 실행 모델

핸들러는 기본으로 Netty 이벤트 루프에서 실행됩니다. JDBC처럼 스레드를 막는 코드는 `@Blocking`이나 `blocking { }`을 사용해 워커 풀에서 실행하세요.

## 이벤트 루프 {#이벤트루프}

일반 핸들러와 `suspend` 핸들러 모두 요청을 받은 이벤트 루프 스레드에서 실행됩니다. 코루틴이 일시 중단되면 스레드는 다른 요청을 처리합니다. 코루틴은 같은 이벤트 루프에서 재개됩니다.

이벤트 루프 스레드 하나가 여러 연결을 담당합니다. 핸들러가 이 스레드에서 JDBC, `Thread.sleep`, 파일 I/O, 블로킹 HTTP 클라이언트를 호출하면 같은 이벤트 루프의 다른 요청도 호출이 끝날 때까지 기다립니다.

vaxcer는 [큰 JSON 요청 본문](./json#large-bodies)을 `Dispatchers.Default`에서 디코딩할 수 있습니다. 핸들러는 이때도 이벤트 루프나 `@Blocking`으로 지정한 워커 풀에서 실행됩니다.

## 블로킹 코드

핸들러 전체가 블로킹 작업이면 함수에 `@Blocking`을 붙이세요. 컨트롤러 클래스에 붙이면 모든 핸들러를 워커 풀에서 실행합니다.

```kotlin
import org.vaxcer.web.annotation.Blocking

@GetMapping("/report")
@Blocking
fun report(): Report = legacyJdbcDao.loadReport()
```

`@Blocking` 핸들러가 `Flow`로 스트리밍 응답을 반환하면 그 `Flow`도 워커 풀에서 실행됩니다. 클라이언트가 연결을 끊으면 `Flow`의 코루틴을 취소합니다.

핸들러에서 일부 호출만 블로킹이면 해당 호출을 `blocking { }`으로 감싸세요. 다음 예제는 워커에서 파일 크기를 읽습니다.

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

### 워커 대기열 제한

기본 설정에서는 블로킹 작업을 최대 64개까지 동시에 실행합니다. 나머지 작업은 대기 개수와 시간에 제한 없이 기다립니다. 대기열을 제한하려면 `profile.toml`에 `max-pending`과 `queue-timeout`을 설정하세요.

```toml
[vaxcer.blocking]
threads = 64
max-pending = 256
queue-timeout = "500ms"
```

이 설정에서 워커 64개가 모두 작업 중이면 최대 256개 작업이 기다립니다. 대기열이 가득 차면 다음 작업을 즉시 거절합니다. `max-pending = 0`이면 빈 워커가 없을 때 바로 거절합니다.

워커를 500ms 동안 기다린 작업도 거절합니다. 실행 시간은 이 제한에 포함되지 않습니다. 코루틴은 일시 중단될 때 워커를 반납하므로 재개할 때 다시 기다리거나 거절될 수 있습니다. 워커에서 `blocking { }`을 중첩 호출하면 같은 워커를 사용합니다.

작업이 거절되면 다음과 같이 응답합니다.

- HTTP 요청에는 기본 오류 핸들러가 `503 Service Unavailable`을 반환합니다. 이미 응답 헤더를 보냈다면 스트림을 종료합니다.
- WebSocket 핸들러가 거절 예외를 처리하지 않으면 코드 1013(나중에 다시 시도)으로 세션을 닫습니다.

`launch(BlockingDispatcher.dispatcher)`로 시작한 작업은 거절돼도 자식 코루틴만 취소되고 부모 코루틴은 정상적으로 끝날 수 있습니다. 호출자가 거절을 감지해야 한다면 `blocking { }`이나 `async(BlockingDispatcher.dispatcher) { ... }.await()`를 사용하세요.

블로킹 핸들러의 리소스 정리 코드에서 `suspend` 함수를 호출한다면 정리 코드만 `withContext(NonCancellable + Dispatchers.IO) { ... }`로 감싸세요. `NonCancellable`만 쓰면 재개할 때 워커 대기열에서 거절될 수 있습니다. 이 블록은 짧게 유지하고 안에서 `blocking { }`을 호출하지 마세요.

## 블로킹 감지

코루틴이 이벤트 루프 스레드에서 `vaxcer.blocking.warn-threshold`(기본값 200ms) 이상 일시 중단 없이 실행되면 vaxcer가 그 스레드의 스택 트레이스를 경고 로그에 남깁니다. 스택 트레이스에서 블로킹 호출을 찾아 `@Blocking`이나 `blocking { }`으로 옮기세요. 운영 환경에서도 사용할 수 있습니다. 감지를 끄려면 `vaxcer.blocking.detection = false`로 설정하세요.

## 요청 컨텍스트

요청 ID를 읽거나 요청 범위의 값을 저장하려면 `RequestContext`를 사용하세요. 코루틴이 다른 스레드에서 재개돼도 같은 값을 읽습니다. 핸들러 파라미터로 받거나 `suspend` 함수에서 `currentRequestContext()`를 호출하세요.

```kotlin
import org.vaxcer.runtime.currentRequestContext

suspend fun audit() {
    val ctx = currentRequestContext()     // Throws outside a request. Use currentRequestContextOrNull() to get null.
    log.info("request {}", ctx.requestId)
    ctx["userId"] = 42                    // Request-scoped attribute
}
```

## 요청 ID와 로그 {#요청-id-와-로그}

로그에 요청 ID를 넣으려면 로그 패턴에 SLF4J MDC의 `requestId`를 추가하세요.

```xml
<pattern>%d %-5level [%X{requestId}] %logger - %msg%n</pattern>
```

서버는 요청의 `X-Request-Id` 헤더를 요청 ID로 사용합니다. 값은 1~128자여야 하며 문자, 숫자, `-_.:`만 쓸 수 있습니다. 헤더가 없거나 값이 조건에 맞지 않으면 새 ID를 만듭니다. 핸들러가 응답에 `X-Request-Id`를 지정하지 않으면 같은 ID를 응답 헤더에 넣습니다.

다른 값도 로그에 넣으려면 `org.vaxcer.runtime.withLoggingContext`를 사용하세요. `withLoggingContext("orderId" to id) { ... }` 블록 안에서는 코루틴이 다른 스레드로 이동해도 MDC 값이 유지됩니다.

## 연결 처리

- HTTP/1.1에서는 한 연결의 요청을 하나씩 처리해 응답 순서를 유지합니다. HTTP/2나 HTTP/3를 켜면 한 연결에서 여러 요청을 동시에 처리할 수 있습니다.
- 클라이언트가 연결을 끊으면 처리 중인 핸들러 코루틴이 취소됩니다.
- HEAD 요청을 처리할 핸들러가 없으면 GET 핸들러를 실행하고 응답 본문을 생략합니다.

서버에서 사용할 전송 방식과 필요한 라이브러리는 [Netty 전송 방식 선택](./server#transport){#전송-계층}을 참고하세요.

## 백그라운드 작업 {#fixed-delay-jobs}

<span id="cron-jobs"></span>

반복 작업을 등록하려면 [작업이 끝난 뒤 일정 시간 기다리기](./background-jobs#fixed-delay-jobs) 또는 [지정한 시각에 실행하기](./background-jobs#cron-jobs)를 참고하세요.
