---
description: Read JSON and CBOR requests, return CSV and other formats, and serve file and ZIP downloads
---

# Request and response formats

To respond with an object in a format other than [JSON](./json), such as CSV or CBOR, annotate the handler or its controller class with `@Produces`. To read a request body in another format, use [`@Consumes`](#request-body).

The following controller offers JSON and CBOR for one user, and JSON and CSV for the list. Apply the [serialization plugin](./json) and add the CBOR dependency in your application's `build.gradle.kts`.

```kotlin
dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-cbor:1.13.0")
}
```

```kotlin
import kotlinx.serialization.Serializable
import org.vaxcer.web.annotation.*
import org.vaxcer.web.http.MediaType

@Serializable
data class User(val id: Long, val name: String)

@Controller
@RequestMapping("/users")
class UserController(private val users: UserService) {
    @GetMapping("/{id}")
    @Produces(MediaType.APPLICATION_JSON, MediaType.APPLICATION_CBOR)
    suspend fun get(@PathVariable id: Long): User = users.get(id)

    @GetMapping
    @Produces(MediaType.APPLICATION_JSON, MediaType.TEXT_CSV)
    suspend fun list(): List<User> = users.list()

    @GetMapping("/help")
    @Produces(MediaType.TEXT_HTML)
    fun help(): String = "<h1>Users</h1>"
}
```

## Supported formats {#formats}

| Format | Media types | Return type | Dependency to add |
|---|---|---|---|
| JSON | `application/json`, types ending in `+json` | Serializable value | None |
| CSV | `text/csv` | Serializable object or collection of objects | None |
| CBOR | `application/cbor` | Serializable value | `org.jetbrains.kotlinx:kotlinx-serialization-cbor:1.13.0` |
| Plain text | `text/plain` | Number, Boolean, enum, UUID, date, or time | None |
| HTML, JavaScript, CSS, SVG, and others | Any type | `String` | None |
| Images, PDF, and others | Any type | `ByteArray`, `Path`, `File` | None |
| [HTML template](./templates) | `text/html` | `View` | A template engine |
| NDJSON, SSE | See [Streaming](./streaming#responses) | `Flow<T>` | None |

The server sends a `String`, `ByteArray`, or file without conversion. It encodes a string with the `charset` in the `Content-Type`, or with UTF-8 if there is none. A handler that returns a string with `@Produces(MediaType.TEXT_HTML)` sends `Content-Type: text/html; charset=UTF-8`. The server does not add a `charset` to SSE or bytes.

The application does not start if the return type cannot be written in the CSV or CBOR format listed in `@Produces`. A type without a JSON serializer is not checked at startup. The server returns 500 when it handles the request.

To send a list as CSV or CBOR, declare all type arguments, as in `List<User>` or `ResponseEntity<List<User>>`. With `Any` or `ResponseEntity<*>`, the server checks the type when it handles the request and cannot know the element type of a list. It then responds in a format from `@Produces` that can encode the list, such as JSON, or returns 500 if there is none.

With `KotlinxJsonCodec`, the built-in CBOR codec uses the serializers you register in the [application's `Json` instance](./json#json-mapper). A type with a JSON-only serializer, such as `JsonObject`, cannot be written as CBOR.

The built-in CBOR codec reads and writes `ByteArray` properties as byte strings. If your Kotlin client uses `kotlinx.serialization`, configure it with `Cbor { alwaysUseByteString = true }`.

## CSV {#csv}

If you return a list of the following `Contact` as CSV, the first line contains the column names.

```kotlin
import kotlinx.serialization.Serializable

@Serializable
data class Address(val city: String, val zip: String?)

@Serializable
data class Contact(val name: String, val address: Address?, val tags: List<String>)
```

```csv
name,address.city,address.zip,tags
Kim,Seoul,,a;b
Lee,,,
```

- An empty list still sends the column names.
- A nested object becomes separate columns such as `address.city`. A list of plain values goes into one cell, joined with semicolons.
- `null` becomes an empty cell. If a row has only one column and its value is empty, the writer emits `""` to distinguish the row from a blank line.
- A list of objects, a `Map`, or a type that refers to itself has no fixed set of columns. The application does not start if you declare `text/csv` for a type with such a property.

With `KotlinxJsonCodec`, the naming strategy and serializers in the application's `Json` instance also apply to CSV column names and values. Register the serializer of a `@Contextual` field in the same `Json` instance.

`encodeDefaults = false` does not apply to CSV, so default values are written. If a serializer omits a value, as it does for a field with `@EncodeDefault(EncodeDefault.Mode.NEVER)`, the CSV conversion fails. Remove the annotation or use a separate type for CSV.

### Prevent spreadsheet formulas

If a value supplied by a user starts with `=`, `+`, `-`, or `@`, a spreadsheet application can run it as a formula. If people open your CSV in a spreadsheet, register this Vaxel. It puts an apostrophe (`'`) in front of text that starts with one of these characters, a tab, or a carriage return. Numbers stay unchanged.

```kotlin
import org.vaxcer.core.Configuration
import org.vaxcer.core.Vaxel
import org.vaxcer.web.mvc.CsvBodyWriter
import org.vaxcer.web.mvc.MessageBodyWriter

@Configuration
class CsvConfig {
    @Vaxel
    fun csvWriter(): MessageBodyWriter = CsvBodyWriter(escapeFormulas = true)
}
```

A program that reads this CSV sees `'+8210...` instead of `+8210...`. For this reason, `escapeFormulas` defaults to `false`.

### Charset

CSV responses use UTF-8 by default. If you set another charset, as in `@Produces("text/csv; charset=EUC-KR")`, characters that it cannot encode are replaced without an error. In EUC-KR, for example, `김똠` becomes `김?`. Use UTF-8 to preserve the text.

If the [native image](./native-image) does not contain the requested charset, the server returns 500. The image contains UTF-8, UTF-16, US-ASCII, ISO-8859-1, and the default charset of the build environment. For another charset such as EUC-KR, add this option to `build.gradle.kts`. It includes all JDK charsets, so the executable becomes larger.

```kotlin
graalvmNative {
    binaries.named("main") {
        buildArgs.add("-H:+AddAllCharsets")
    }
}
```

## How the format is chosen {#precedence}

1. The `Content-Type` set on a `ResponseEntity`
2. `@Produces` on the method
3. `@Produces` on the class
4. The default format of the return type

To choose a format at run time, set the `Content-Type` header on a `ResponseEntity`.

```kotlin
@GetMapping("/{id}/export")
suspend fun export(@PathVariable id: Long): ResponseEntity<User> =
    ResponseEntity.ok(users.get(id)).header("Content-Type", users.exportFormat(id))
```

If the object cannot be written in the format named by the header, the server returns 500 and logs the cause. `@Produces` does not apply to a returned `HttpResponse`.

A class-level `@Produces` does not apply to error responses. To change an error format, annotate the `@ExceptionHandler` method with `@Produces`.

## Select with Accept {#accept}

When `@Produces` lists several formats, the server uses the most specific matching range in `Accept` to find the `q` weight for each format. It sends the format with the highest weight. For the JSON and CSV handler above, `Accept: application/json;q=0.1, */*;q=0.5` gives JSON a weight of 0.1 and CSV a weight of 0.5, so the server sends CSV.

Ties follow the order in `Accept`. If the same range matches several formats, their order in `@Produces` decides. When `Accept` is missing or no format has a positive weight, the server uses the first format in `@Produces` instead of returning 406. The server adds `Accept` to the `Vary` header of the response.

Request CSV from the controller above.

```sh
curl -H 'Accept: text/csv' http://localhost:8080/users
```

```csv
id,name
1,Kim
2,Lee
```

Without `@Produces`, or with a single format, the server does not check `Accept`.

## Files {#files}

Return a `Path` or `File` to send the file's contents. If you do not set a `Content-Type`, the file extension determines it. Call `attachment` with a file name to make the browser save the file.

```kotlin
@GetMapping("/reports/{id}")
suspend fun download(@PathVariable id: Long): ResponseEntity<Path> {
    val report = reports.get(id)
    return ResponseEntity.ok(report.path).attachment("${report.title}.pdf")
}
```

- For a file that would return 200, both GET and HEAD check `If-None-Match` and `If-Modified-Since`. Only GET honors a [byte range](./static-files#range-requests) in the `Range` header.
- The server returns 404 if the path is not a regular file.
- Do not append a request value to a path. A value such as `../` can expose other files. Look up the path in your own storage, as in the example.

`attachment` also works with other bodies. For example, set it on a list sent as CSV to have the browser save it as a file.

## ZIP {#zip}

Use `ResponseEntity.zip` to send several files at once. Call `entry` with a name and its content, which can be a string, a `ByteArray`, a `Path`, or a `Flow<ByteArray>`.

```kotlin
@GetMapping("/orders/{id}/documents")
@Produces(MediaType.APPLICATION_ZIP)
suspend fun documents(@PathVariable id: Long): ResponseEntity<Flow<ByteArray>> {
    val order = orders.get(id)
    return ResponseEntity.zip("order-$id.zip") {
        entry("invoice.pdf", order.invoicePath)
        entry("memo.txt", order.memo)
    }
}
```

`zip` sets the `Content-Type` and the download name. In this example, `@Produces` makes the OpenAPI document show `application/zip`.

- The server sends the status before it runs the ZIP block. If the block throws, the server closes the connection on HTTP/1.1 or the affected stream on HTTP/2 and HTTP/3. To report a lookup or validation failure with a status code, finish that work before you call `zip`.
- The server compresses and sends the archive in chunks, so it does not hold a large file in memory. The block runs on the blocking worker pool.
- Use a relative entry name such as `reports/invoice.pdf`, with `/` as the separator. Empty path segments and the segments `.` and `..` are invalid.

## Request bodies {#request-body}

List the accepted formats in `@Consumes`. The server then reads `@RequestBody` according to the request's `Content-Type`. To accept CBOR, include [the CBOR dependency](#formats).

If you add this method to the `UserController` above, `POST /users/preview` reads JSON or CBOR and returns the user as JSON.

```kotlin
@PostMapping("/preview")
@Consumes(MediaType.APPLICATION_JSON, MediaType.APPLICATION_CBOR)
fun preview(@RequestBody user: User): User = user
```

To check it, get a user as CBOR and send those bytes to the handler.

```sh
curl -s -H 'Accept: application/cbor' http://localhost:8080/users/1 -o user.cbor
curl -H 'Content-Type: application/cbor' --data-binary @user.cbor http://localhost:8080/users/preview
```

- A format that is not listed returns 415. Malformed input returns 400.
- A request without a `Content-Type` is read as the first listed format.
- Without `@Consumes`, objects are read from JSON only. Handlers that take a `String` or `ByteArray` read the text or bytes directly.
- `@Consumes` on a method replaces the one on its class. It also applies to `String` and `ByteArray` bodies.
- CSV bodies are not converted to objects. Accept a `String` or `Flow<String>` and parse it yourself.

## Add a format {#custom}

To send or receive objects in XML, YAML, or another format, register a `MessageBodyWriter` Vaxel for responses and a `MessageBodyReader` Vaxel for requests. List the media type in the handler's `@Produces` or `@Consumes`. A reader must throw `BindingException` for a malformed body so that the server returns 400.

This example writes a `Contact` as a vCard. `VCardFormatter` is a type that your application implements.

```kotlin
import org.vaxcer.core.Component
import org.vaxcer.web.mvc.MessageBodyWriter
import kotlin.reflect.KType

@Component
class VCardWriter(private val cards: VCardFormatter) : MessageBodyWriter {
    override val mediaTypes = listOf("text/vcard")
    override fun supports(type: KType) = type.classifier == Contact::class
    override fun write(value: Any, type: KType, contentType: String): ByteArray =
        cards.format(value as Contact).toByteArray()
}
```

If several writers support the same format and type, the one with the lowest [`@Order`](./di) value applies. To change JSON encoding, register a [`JsonCodec` Vaxel](./json#custom-codec). The application does not start if a `MessageBodyWriter` or `MessageBodyReader` declares a JSON media type.
