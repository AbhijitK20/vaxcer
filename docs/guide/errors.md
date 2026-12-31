---
description: HTTP 오류 응답, 예외 핸들러 선택 순서
---

# 예외 처리 {#예외-처리와-검증}

## 기본 오류 응답 {#기본-에러-응답}

핸들러에서 원하는 상태 코드로 오류를 응답하려면 `ResponseStatusException`을 던지세요.

```kotlin
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpStatus

suspend fun find(id: Long): User =
    repository.findById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "User $id was not found")
```

서버는 다음 JSON으로 응답합니다.

```json
{"status":404,"error":"Not Found","message":"User 99 was not found","path":"/users/99"}
```

오류마다 응답하는 상태 코드는 다음과 같습니다.

| 조건 | HTTP 응답 |
|---|---|
| `ResponseStatusException(status, reason)` | 지정한 상태 코드. `reason`이 `message`가 됩니다. |
| 바인딩 실패 (변환 실패, 필수 값 없음, 잘못된 JSON) | 400 |
| <span id="검증"></span>[검증 실패](./validation) | 400, `errors: [{"field":..., "message":...}]` 추가 |
| 일치하는 라우트가 없음 | 404 |
| 경로는 있지만 요청 메서드를 지원하지 않음 | 405. 허용하는 메서드를 `Allow` 헤더에 포함 |
| [블로킹 워커 큐](./execution-model#워커-대기열-제한)가 가득 차거나 대기 시간이 지남 | 503. 이미 스트리밍 중이면 전송을 중단합니다. |
| [로컬 캐시](./local-cache#동시-조회-수-제한)가 동시 조회 한도에 도달해 새 조회를 거절함 | 503, `message` 없음 |
| 그 밖의 예외 | 500, `message` 없음. 서버 로그에 스택 트레이스를 남깁니다. |

오류 응답 형식을 바꾸려면 `ErrorHandler` Vaxel을 등록하세요. 이 Vaxel이 기본 핸들러인 `DefaultErrorHandler`를 대체합니다.

## Problem Details 형식 {#problem-details}

[RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) 형식으로 오류를 응답하려면 `vaxcer.server.problem-details`를 켜세요.

```toml
[vaxcer.server]
problem-details = true
```

기본 오류 핸들러가 `Content-Type: application/problem+json`으로 응답합니다. 앞의 404 응답은 다음과 같이 바뀝니다.

```json
{"type":"about:blank","title":"Not Found","status":404,"detail":"User 99 was not found","instance":"/users/99"}
```

| 기본 형식 | Problem Details 형식 |
|---|---|
| `status` | `status` |
| `error` | `title` |
| `message` | `detail` |
| `path` | `instance` |
| 없음 | `type`. 항상 `about:blank` |

검증 실패 응답에는 같은 `errors` 배열이 추가됩니다. 예상하지 못한 예외로 생긴 500 응답에는 `detail`이 없습니다. `ResponseStatusException`에 지정한 사유는 상태 코드가 500이어도 `detail`에 들어갑니다.

이 설정은 `DefaultErrorHandler`가 만드는 응답에만 적용됩니다. `@ExceptionHandler`의 반환값, 직접 등록한 `ErrorHandler`, [보안 모듈](./security#오류-응답)의 토큰 인증과 폼 로그인이 보내는 401·403 응답, [요청 횟수 제한](./rate-limiting)의 429 응답은 바뀌지 않습니다. `ControllerTestClient`는 항상 기본 형식으로 응답합니다.

## @ExceptionHandler

예외를 다른 응답으로 바꾸려면 `@ExceptionHandler`를 붙인 함수를 작성하세요. 컨트롤러에 두면 그 컨트롤러의 예외만 처리합니다. 여러 컨트롤러에서 함께 쓰거나 필터와 인터셉터의 예외를 처리하려면 `@ControllerAdvice` 클래스에 두세요.

```kotlin
import org.vaxcer.web.annotation.ControllerAdvice
import org.vaxcer.web.annotation.ExceptionHandler
import org.vaxcer.web.annotation.ResponseStatus
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.http.ResponseEntity
import org.vaxcer.web.http.StandardHttpStatus

class DuplicateKeyException(val key: String) : RuntimeException()

@ControllerAdvice
class ApiErrors {
    @ExceptionHandler
    @ResponseStatus(status = StandardHttpStatus.CONFLICT)
    fun conflict(e: DuplicateKeyException): Map<String, String> = mapOf("error" to "duplicate", "key" to e.key)

    @ExceptionHandler(IllegalArgumentException::class, IllegalStateException::class)
    fun badRequest(e: RuntimeException, request: HttpRequest): ResponseEntity<Map<String, String?>> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST, mapOf("message" to e.message, "path" to request.path))
}
```

- 처리할 예외 타입을 `@ExceptionHandler(...)`의 인자로 지정합니다. 생략하면 함수의 예외 파라미터 타입을 사용합니다.
- 파라미터로 예외, `HttpRequest`, `HttpHeaders`, `RequestContext`를 받을 수 있습니다.
- 반환값에는 [컨트롤러 핸들러와 같은 규칙](./controllers#반환값)을 적용합니다. 컨트롤러 클래스에 붙인 `@Produces`는 적용하지 않습니다.
- 서버는 컨트롤러 안에서 핸들러를 먼저 찾고, 없으면 `@ControllerAdvice`에서 찾습니다. 같은 범위에서는 상속 계층에서 발생한 예외와 가장 가까운 타입을 선언한 핸들러를 선택합니다. 일치하는 핸들러가 없으면 `ErrorHandler`가 처리합니다.
- `Exception`만 선언한 핸들러는 `ResponseStatusException`과 그 하위 타입을 받지 않습니다. 404, 405, 바인딩 실패, 검증 실패가 여기에 속합니다. 이 오류를 처리하려면 `ResponseStatusException`이나 `BindingException` 같은 하위 타입을 선언하세요.
- 핸들러에서 블로킹 코드를 호출한다면 `@Blocking`을 붙여 워커 풀에서 실행하세요.
