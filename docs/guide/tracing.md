---
description: OpenTelemetry로 서버 요청과 HTTP 클라이언트 호출을 추적하고 로그에 trace ID 남기기
---

# 분산 추적

`vaxcer-tracing` 모듈로 서버 요청과 HTTP 클라이언트 호출을 OpenTelemetry span으로 기록할 수 있습니다. W3C Trace Context 전파를 설정하면 수신 요청의 `traceparent` 헤더를 읽고, `WebClient`와 `@HttpClient` 호출에도 이 헤더를 추가합니다.

`build.gradle.kts`에 의존성을 추가하세요.

```kotlin
implementation("org.vaxcer:vaxcer-tracing:1.5.0")
```

`profile.toml`에서 추적을 켜세요. 기본으로는 꺼져 있습니다.

```toml
[vaxcer.tracing]
enabled = true
```

## OpenTelemetry SDK 연결

이 모듈은 OpenTelemetry API만 사용합니다. span을 수집기로 보내려면 SDK와 익스포터를 추가하세요. 버전은 `vaxcer-tracing`이 가져오는 OpenTelemetry BOM이 정합니다.

```kotlin
implementation("io.opentelemetry:opentelemetry-sdk-extension-autoconfigure")
runtimeOnly("io.opentelemetry:opentelemetry-exporter-otlp")
```

다음 코드는 `OTEL_*` 환경 변수로 SDK를 구성하고 Vaxel로 등록합니다.

```kotlin
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel

@Configuration
class TelemetryConfiguration {
    @Vaxel
    fun openTelemetry(): OpenTelemetry = AutoConfiguredOpenTelemetrySdk.initialize().openTelemetrySdk
}
```

`OpenTelemetry` Vaxel이 없으면 `GlobalOpenTelemetry`를 사용합니다. SDK나 에이전트를 구성하지 않으면 기본 구현은 span을 기록하지 않습니다.

## 서버 span

| 항목 | 값 |
|---|---|
| 이름 | `GET /users/{id}`처럼 메서드와 등록한 경로 패턴. 경로를 찾지 못한 요청은 메서드만 씁니다. |
| 종류 | `SERVER` |
| 속성 | `http.request.method`, `http.route`, `url.path`, `url.scheme`, `client.address`, `user_agent.original`, `http.response.status_code` |

다음 경우에 span 상태를 `ERROR`로 지정합니다.

- 응답 상태 코드가 500 이상입니다.
- 필터나 응답 스트림이 실패했습니다.
- 요청 제한 시간 초과, 응답 쓰기 시간 초과, 서버 종료처럼 서버가 요청을 취소했습니다.

클라이언트가 연결을 끊어 취소된 요청은 `ERROR`로 지정하지 않습니다.

스트리밍 응답의 span은 스트림이 끝날 때 닫힙니다. 스트림 안에서 보낸 호출도 같은 trace에 속합니다. 쿼리 문자열은 기록하지 않습니다. [forwarded 헤더 처리](./server#리버스-프록시-뒤에서-실행하기)를 켜면 `client.address`와 `url.scheme`은 원래 클라이언트의 값입니다.

## 클라이언트 span

기본 `WebClient`와 이를 사용하는 `@HttpClient` 프록시는 호출마다 span을 만들고 `traceparent` 헤더를 추가합니다.

| 항목 | 값 |
|---|---|
| 이름 | `GET`처럼 메서드만 씁니다. |
| 종류 | `CLIENT` |
| 속성 | `http.request.method`, `url.full`, `server.address`, `http.response.status_code`. URL에 포트를 명시하면 `server.port`도 기록합니다. |

`url.full`에서는 사용자 정보, 쿼리 문자열, 프래그먼트를 뺍니다. 응답 코드가 400 이상이거나 호출에 실패하면 span 상태를 `ERROR`로 지정합니다. `withTimeout`을 포함해 호출자가 취소한 호출은 `ERROR`로 지정하지 않습니다.

## 예외 기록

`exception` 이벤트에는 예외 클래스 이름(`exception.type`)만 기록합니다. 예외 메시지와 스택 트레이스에는 인증 정보나 요청 URL이 포함될 수 있어 기록하지 않습니다.

핸들러에서 발생한 예외는 [오류 응답](./errors)으로 바뀌므로 서버 span에 `exception` 이벤트를 남기지 않습니다. 필터나 응답 스트림이 실패하거나 요청이 취소되면 이벤트를 남깁니다.

## 로그에 trace ID 남기기

요청을 처리하는 동안 MDC의 `traceId`, `spanId` 키에 현재 요청의 ID가 들어갑니다. 응답 스트림 안에서 실행하는 코드에도 같은 값이 들어갑니다. 다음은 Logback 패턴에 `traceId`를 추가한 예입니다.

```xml
<pattern>%d %-5level [%X{traceId}] %logger - %msg%n</pattern>
```
