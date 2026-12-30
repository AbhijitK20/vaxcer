---
description: HTTP error responses and exception handler resolution
---

# Exception handling {#exception-handling-and-validation}

## Default error response

To respond with an error status from a handler, throw `ResponseStatusException`.

```kotlin
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpStatus

suspend fun find(id: Long): User =
    repository.findById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "User $id was not found")
```

The server responds with this JSON.

```json
{"status":404,"error":"Not Found","message":"User 99 was not found","path":"/users/99"}
```

Each error has the following status code.

| Condition | HTTP response |
|---|---|
| `ResponseStatusException(status, reason)` | Specified status, with `reason` as the `message` |
| Binding failure (conversion error, missing required value, or invalid JSON) | 400 |
| <span id="validation"></span>[Validation failure](./validation) | 400 with an additional `errors: [{"field":..., "message":...}]` array |
| No matching route | 404 |
| Path exists but does not support the request method | 405 with the supported methods in the `Allow` header |
| The [blocking worker queue](./execution-model#limit-the-worker-queue) is full or the wait expires | 503. If streaming has started, the server stops the transfer. |
| The [local cache](./local-cache#limit-concurrent-loads) rejects a new load at its concurrency limit | 503 without a `message` field |
| Other exception | 500 without a `message` field. The server logs the stack trace. |

To change the error format, register an `ErrorHandler` Vaxel. It replaces the default handler, `DefaultErrorHandler`.

## Problem Details format {#problem-details}

To return errors in the [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) format, turn on `vaxcer.server.problem-details`.

```toml
[vaxcer.server]
problem-details = true
```

The default error handler responds with `Content-Type: application/problem+json`. The 404 response above changes to this one.

```json
{"type":"about:blank","title":"Not Found","status":404,"detail":"User 99 was not found","instance":"/users/99"}
```

| Default format | Problem Details format |
|---|---|
| `status` | `status` |
| `error` | `title` |
| `message` | `detail` |
| `path` | `instance` |
| None | `type`. Always `about:blank` |

A validation failure adds the same `errors` array. An unexpected exception produces a 500 response without `detail`. The reason of a `ResponseStatusException` appears in `detail`, even for status 500.

This setting applies only to responses from `DefaultErrorHandler`. It does not change the return value of an `@ExceptionHandler`, a custom `ErrorHandler`, the 401 and 403 responses that token authentication and form login in the [security module](./security#error-responses) send, or the 429 responses of [rate limiting](./rate-limiting). `ControllerTestClient` always uses the default format.

## @ExceptionHandler

To turn an exception into another response, write a function with `@ExceptionHandler`. In a controller, it handles only exceptions from that controller. To share it across controllers or to handle exceptions from filters and interceptors, put it in a `@ControllerAdvice` class.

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

- Pass exception types to `@ExceptionHandler(...)`. If you omit them, vaxcer uses the type of the function's exception parameter.
- The handler can receive the exception, `HttpRequest`, `HttpHeaders`, and `RequestContext`.
- Return values follow the [same rules as controller handlers](./controllers#return-values). A `@Produces` on the controller class does not apply.
- The server looks in the controller first, then in `@ControllerAdvice`. Within each scope, it selects the handler that declares the closest type in the exception's class hierarchy. If no handler matches, `ErrorHandler` handles the exception.
- A handler that declares only `Exception` does not receive `ResponseStatusException` or its subtypes. These include 404, 405, binding failures, and validation failures. To handle them, declare `ResponseStatusException` or a subtype such as `BindingException`.
- If a handler calls blocking code, add `@Blocking` to run it on the worker pool.
