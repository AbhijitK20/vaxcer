---
description: Route annotations, parameter binding, type conversion, return values, and cookies
---

# Controllers

Annotate the controller class with `@Controller` and give each handler an HTTP method and path. A controller is a Vaxel, so it receives services such as `OrderService` through the constructor. To validate the order request with `@Valid`, [add Hibernate Validator](./validation).

For the default [JSON codec](./json), apply the serialization plugin and add `@Serializable` to `CreateOrder` and `Order`.

```kotlin
import org.vaxcer.web.annotation.*
import org.vaxcer.web.http.StandardHttpStatus
import jakarta.validation.Valid

@Controller
@RequestMapping("/orders")
class OrderController(private val orders: OrderService) {
    @GetMapping
    suspend fun list(@RequestParam page: Int = 1, @RequestParam size: Int = 20): List<Order> = orders.list(page, size)

    @GetMapping("/{id}")
    suspend fun get(@PathVariable id: Long): Order = orders.get(id)

    @PostMapping
    @ResponseStatus(status = StandardHttpStatus.CREATED)
    suspend fun create(@RequestBody @Valid request: CreateOrder): Order = orders.create(request)

    @DeleteMapping("/{id}")
    @ResponseStatus(204)
    suspend fun delete(@PathVariable id: Long) = orders.delete(id)
}
```

## Route mappings

| Annotation | HTTP method |
|---|---|
| `@GetMapping(path)` | GET |
| `@PostMapping(path)` | POST |
| `@PutMapping(path)` | PUT |
| `@PatchMapping(path)` | PATCH |
| `@DeleteMapping(path)` | DELETE |
| `@RequestMapping(path, methods = [HttpMethod.GET, HttpMethod.POST])` | The specified methods. On a class, the path sets a prefix for its handlers. |

- A path variable such as `{name}` matches one path segment.
- To specify methods as strings, use `method = ["GET", "POST"]`.
- If `/orders/latest` and `/orders/{id}` both match the request path, the router selects `/orders/latest`.
- The router ignores trailing slashes and empty segments. `/a/` and `/a` match the same path.
- The application does not start if the same HTTP method and path are registered twice.
- If no route matches the path, the server returns 404. If the path exists but the method is unsupported, it returns 405 and lists the supported methods in the `Allow` header.

When you add a method to the same path, keep the variable names. If `GET /orders/{id}` is registered and you add `PATCH /orders/{orderId}`, the application does not start. A different path such as `POST /orders/{orderId}/items` can use a different name.

## Parameters

| Declaration | Value |
|---|---|
| `@PathVariable("id") orderId: Long` | Binds `{id}` from the path to the Kotlin parameter `orderId`. When both names match, `@PathVariable` alone is enough. |
| `@RequestParam q: String` | Query parameter `q`. Declare `List<T>` to receive all values with that name. |
| `@RequestHeader(header = HttpHeader.AUTHORIZATION) token: String` | The `Authorization` header |
| `@RequestHeader("X-Tenant") tenant: String` | The `X-Tenant` header. Without a name, the parameter `xTenant` reads the `x-tenant` header. |
| `@RequestBody body: CreateOrder` | The default [JSON codec](./json) decodes the body into an `@Serializable` DTO. Add `@Valid` to validate its fields. Use [`@Consumes`](./formats#request-body) for other formats. |
| `@RequestBody body: String` | The body decoded with the `charset` in `Content-Type`, or with UTF-8 if there is none. An invalid or unsupported charset returns 415. |
| `@RequestBody body: ByteArray` | The raw request bytes |
| `@CookieValue session: String` | The `session` cookie. Use `@CookieValue("sid")` to bind a different name. |
| `@FormField name: String` | <span id="forms-and-file-uploads"></span>A form field. See [Forms and file uploads](./forms-and-uploads). |
| `@FormField file: FilePart` | An uploaded file. Declare `List<FilePart>` to receive all files with that name. |
| `form: Form` | The complete form |
| `request: HttpRequest` | The complete request |
| `headers: HttpHeaders` | Request headers |
| `request: PageRequest` | [Page number and size](#pagination) |
| `ctx: RequestContext` | [Request context](./execution-model#request-context) |
| Unannotated [simple type](#string-conversion) or a collection of one | Query parameter with the same name |

When a request omits a single value, the handler receives its Kotlin default, or `null` for a nullable parameter with no default. A missing required value produces HTTP 400. For a single value other than `String`, an empty value such as `?page=` counts as omitted. If you put `@NotNull` on a validated parameter, validation runs before Kotlin supplies the default. [HTTP parameter validation](./validation#validate-path-and-query-parameters)

A handler that overrides a method of an interface or superclass uses the default from the original declaration.

A `List<T>` or `Set<T>` from the query, headers, or a form is empty when the request has no value for it. If the parameter has a default, the handler receives the default. If it is nullable, the handler receives `null`.

The application does not start if an unannotated parameter has a type that is not in the table. To bind it yourself, register an [`ArgumentResolver`](#custom-parameters). To [read a large request body incrementally](./streaming#request-body), use `Flow` or `RequestBodyStream`.

### Page number and size {#pagination}

Use `PageRequest` to bind `page` and `size` together. The defaults are `page=0` for the first page and `size=20`. The maximum `size` is 100. To change the default and maximum size for a handler, add `@Pagination`.

If the request omits both query parameters, the handler uses its Kotlin default when declared. For example, `request: PageRequest = PageRequest(size = 50)` requests 50 items with no parameters, but only 20 with `?page=1`. To use 50 in both cases and show that default in OpenAPI, declare `@Pagination(defaultSize = 50) request: PageRequest`.

This example uses the [mapped table](../reference/data-access#pagination) named `books`. A request for `GET /books?page=1` skips the first ten books and returns up to ten more.

```kotlin
import org.vaxcer.core.pagination.PageRequest
import org.vaxcer.web.annotation.GetMapping
import org.vaxcer.web.annotation.Pagination

@GetMapping("/books")
suspend fun list(@Pagination(defaultSize = 10, maxSize = 50) request: PageRequest) =
    books.slice(request) { orderBy(Book::displayName) }
```

The server returns HTTP 400 if either value is not an integer, the page is negative, the size is below 1 or above the maximum, or the offset exceeds the range of `Long`. The OpenAPI document includes the two query parameters and the size limits.

### String conversion

vaxcer converts string values from path variables, query parameters, headers, cookies, form fields, and configuration to the declared type by these rules.

| Type | Accepted format |
|---|---|
| `String` | Input string unchanged |
| `Char` | A single character |
| `Byte`, `Short`, `Int`, `Long`, `BigInteger` | Integer string such as `42` |
| `Float`, `Double`, `BigDecimal` | Numeric string such as `3.14` |
| `Boolean` | `true/false`, `yes/no`, `on/off`, `1/0`. Case is ignored. |
| `enum` | Constant name. Case, `-`, and `_` are ignored. |
| `UUID` | UUID string such as `550e8400-e29b-41d4-a716-446655440000` |
| `LocalDate`, `LocalTime`, `LocalDateTime`, `OffsetDateTime`, `ZonedDateTime`, and `Instant` from `java.time` | ISO-8601 |
| `kotlin.time.Duration`, `java.time.Duration` | `500ms`, `30s`, `5m`, `1h`, `2d`, `PT30S`. A value without a unit is in milliseconds. |
| `DataSize` | `512KB`, `10MB`. A value without a unit is in bytes. 1KB is 1,024 bytes. |

For a strict integer or enum, use `@PathVariable(strict = true)` or `@RequestParam(strict = true)`. For a query collection, the rule applies to each element. With `strict = true`, an empty value such as `?count=` does not count as omitted and returns 400.

- `Byte`, `Short`, `Int`, `Long`, and `BigInteger` accept an optional sign followed by ASCII decimal digits. For example, `57`, `-57`, and `+057` are valid. Encode a plus sign as `%2B` in a query. Surrounding whitespace (including a decoded `%20`) and values outside the target type's range fail conversion.
- Enums require the declared name, including case and underscores. A constant named `PLAIN_TEXT` accepts `PLAIN_TEXT` and rejects `plain-text`.

The application does not start if you set `strict = true` on another type.

If vaxcer cannot convert a request value, it raises `BindingException` and the server returns 400. To change the response, handle this exception in an [`@ExceptionHandler`](./errors#exceptionhandler).

## Return values

| Return type | Response |
|---|---|
| `Unit`, `null` | No body |
| `String` | `text/plain; charset=UTF-8` |
| `ByteArray` | `application/octet-stream` |
| `Path`, `File` | [File contents](./formats#files), with a `Content-Type` based on the extension |
| `View` | HTML rendered from a [template](./templates) |
| Other objects | JSON |
| `ResponseEntity<T>` | The specified status and headers. The body follows the rules above for `T`. |
| `HttpResponse` | Status, headers, and body sent as supplied |
| `Flow<T>` | [Streaming response](./streaming#responses). Each element is sent as it becomes available. |

To respond with CSV, HTML, or another format, add [`@Produces`](./formats).

The default status is 200. Use `@ResponseStatus(status = StandardHttpStatus.CREATED)` or `@ResponseStatus(201)` to return 201. For a custom status, pass an integer from 200 to 599, as in `@ResponseStatus(499)`. If the handler returns a `ResponseEntity` or `HttpResponse`, the status of that object applies instead of `@ResponseStatus`.

The application does not start if `@ResponseStatus` declares a 1xx status other than 101. Use 101 only for a [WebSocket upgrade](./websocket) response. If a handler returns any other 1xx response, the default [error handler](./errors) responds with 500.

`HttpResponse` discards any bytes or stream you supply for 1xx, 204, 205, and 304 responses. The server removes `Content-Length` from 1xx and 204 responses and sets it to `0` for 205. For 304, it sends the header only if you set it. Use the body length in bytes that a 200 response to the same request would have. [RFC 9110 §8.6](https://www.rfc-editor.org/rfc/rfc9110.html#section-8.6)

To choose the status or headers at run time, return a `ResponseEntity`. Response objects take `HttpStatus.CREATED` or `StandardHttpStatus.CREATED.httpStatus`. This handler responds with 201 and a `Location` header.

```kotlin
import org.vaxcer.web.http.ResponseEntity

@PostMapping
suspend fun create(@RequestBody request: CreateOrder): ResponseEntity<Order> {
    val order = orders.create(request)
    return ResponseEntity.created("/orders/${order.id}", order)
}
```

Create a `ResponseEntity` with `ok(body)`, `created(location, body)`, `noContent()`, or `status(status, body)`. Call `header(name, value)` to add a header.

<span id="json"></span>
<span id="distinguish-a-missing-patch-field-from-null"></span>

To read a JSON tree or configure the codec, see [JSON requests and responses](./json). To tell a missing PATCH field from `null`, see [Distinguish a missing PATCH field from null](./json#patch-fields).

## Cookies

Read request cookies with `@CookieValue` or `request.cookies`. If a name repeats, the first value wins.

To set a cookie, pass a `Cookie` to `HttpResponse.withCookie()` or `ResponseEntity.cookie()`.

```kotlin
import org.vaxcer.web.http.Cookie
import org.vaxcer.web.http.HttpResponse
import kotlin.time.Duration.Companion.hours

@PostMapping("/login")
suspend fun login(@RequestBody request: LoginRequest): HttpResponse {
    val token = sessions.create(request)
    return HttpResponse.ok("signed in").withCookie(Cookie("session", token, maxAge = 1.hours, secure = true))
}

@PostMapping("/logout")
fun logout(): HttpResponse = HttpResponse.noContent().withCookie(Cookie.expired("session"))
```

A `Cookie` defaults to `Path=/`, `HttpOnly`, and `SameSite=Lax`. Without `maxAge`, it is a session cookie. Set `secure = true` when the site uses HTTPS. `SameSite.NONE` requires `secure = true`. A name or value with a character that could break the header, such as `;`, a space, or a control character, throws `IllegalArgumentException`.

## API versions {#api-versioning}

To serve handlers with different response formats on the same path, use `@ApiVersion`. On a class, it applies to every handler in the class. An annotation on a function takes precedence over the one on its class.

```kotlin
@Controller
class OrderController(private val orders: OrderService) {
    @GetMapping("/orders/{id}")
    suspend fun find(@PathVariable id: Long): OrderV2 = orders.findV2(id)

    @GetMapping("/orders/{id}")
    @ApiVersion("1")
    suspend fun findV1(@PathVariable id: Long): OrderV1 = orders.findV1(id)
}
```

Set where vaxcer reads the version of a request in `vaxcer.server.api-version`. Set `header`, `query-parameter`, or both. If you set both, vaxcer reads the header first. If you set neither and a handler has `@ApiVersion`, the application does not start.

```toml
[vaxcer.server.api-version]
header = "API-Version"
query-parameter = "version"   # Optional.
default-version = "1"         # Optional. Used when a request names no version.
```

For one method and path, vaxcer selects a handler in this order:

1. The `@ApiVersion` handler of the requested version
2. The handler without `@ApiVersion`
3. If neither exists, a 400 response. The message lists the supported versions.

A request without a version asks for `default-version`. If `default-version` is not set, such a request can select only the handler without `@ApiVersion`. In the example above, a request without a version or with `API-Version: 1` calls `findV1`. A request with `API-Version: 2` calls `find`.

- vaxcer compares versions as strings. `1` and `1.0` are different versions.
- All versions of one method and path must have the same path template and must agree on whether they stream the request body. If they differ, or if one version is registered twice, the application does not start. [KSP](./ksp#validation) finds duplicate versions in the same package at build time.
- When no handler serves the requested version, vaxcer returns 400 without trying another path variable route that matches the path.
- When `header` is set, vaxcer adds that header name to `Vary` in the responses of a versioned path. A shared cache keeps one response for each version.
- A configured rule of the [access policies](./security#access-policy) applies to all versions. Set `@AccessPolicy` on each versioned handler.
- The [OpenAPI document](./openapi#limitations) contains one handler for each method and path.
- For a lambda route, set the version with `Router.add(method, path, version, handler)`.

## Custom parameters

Register an `ArgumentResolver` Vaxel to bind request values before the default rules run. At startup, vaxcer calls `binderFor` once per parameter. Returning `null` lets the next resolver inspect the parameter.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.web.mvc.ArgumentBinder
import org.vaxcer.web.mvc.ArgumentResolver
import org.vaxcer.web.mvc.MethodParameter

annotation class CurrentUser

@Component
class CurrentUserResolver(private val auth: AuthService) : ArgumentResolver {
    override fun binderFor(parameter: MethodParameter): ArgumentBinder? {
        if (parameter.annotation<CurrentUser>() == null) return null
        return ArgumentBinder { request -> auth.userOf(request.headers["Authorization"]) }
    }
}

@GetMapping("/me")
suspend fun me(@CurrentUser user: User): User = user
```
