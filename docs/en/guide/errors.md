---
description: HTTP error responses and exception handler resolution
---

# Exception handling {#exception-handling-and-validation}

## Default error response

Without a custom exception handler, the server returns a JSON response like this one.

```json
{"status":404,"error":"Not Found","message":"User 99 was not found","path":"/users/99"}
```

| Condition | HTTP response |
|---|---|
| `ResponseStatusException(status, reason)` | Specified status, with `reason` as the `message` |
| Binding failure (conversion error, missing required value, or invalid JSON) | 400 |
| Validation failure | 400 with an additional `errors: [{"field":..., "message":...}]` array |
| No registered route | 404 |
| Path exists but does not support the request method | 405 with the supported methods in the `Allow` header |
| The [blocking worker queue](./execution-model#limit-the-worker-queue) is full or the wait expires | 503 before the server sends headers. If streaming has started, the server stops the transfer. |
| The [local cache](./local-cache#limit-concurrent-loads) rejects a new load at its concurrency limit | 503 without a `message` field |
| Other exception | 500 without a `message` field. The server logs the stack trace. |

```kotlin
suspend fun find(id: Long): User =
    repository.findById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "User $id was not found")
```

To change the error format, register an `ErrorHandler` Vaxel. It replaces `DefaultErrorHandler`.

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

A validation failure adds the same `errors` array. An unexpected exception produces a 500 response without `detail`. If you throw a `ResponseStatusException` with a reason, the response includes that reason in `detail`, even for status 500.

This setting applies only to responses from `DefaultErrorHandler`. It does not change the return value of an `@ExceptionHandler`, a custom `ErrorHandler`, the 401 and 403 responses of the [security module](./security#error-responses), or the 429 responses of [rate limiting](./rate-limiting). `ControllerTestClient` always uses the default format.

## @ExceptionHandler

Attach `@ExceptionHandler` to a controller method to handle exceptions from that controller. Put the method in a `@ControllerAdvice` class to share it across controllers.

```kotlin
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

- Pass exception types to `@ExceptionHandler(...)`. If omitted, vaxcer uses the type of the method's exception parameter.
- The handler can receive the exception, `HttpRequest`, `HttpHeaders`, and `RequestContext`.
- Return values use the same response conversion rules as regular controller handlers.
- The server looks in the controller first, then in `@ControllerAdvice`. Within each scope, the closest matching exception type wins. If neither scope has a match, `ErrorHandler` handles the exception.
- A handler that declares `ResponseStatusException` also handles its subtypes. To handle binding errors separately, declare `BindingException`. A catch-all handler for `Exception` skips this exception family.
- Mark a handler with `@Blocking` to run it on the worker pool.

## Validation

See [Request validation](./validation) for examples of constraints on body fields, path variables, query parameters, and headers, and the resulting `errors` array.
