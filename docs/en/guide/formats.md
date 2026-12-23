---
description: "Read XML and YAML requests, return CSV and other formats, and serve file and ZIP downloads"
---

# Request and response formats

By default, the server reads and writes objects as JSON. To respond in another format, annotate the handler or its controller class with `@Produces`. To read a request body in another format, use [`@Consumes`](#request-body). To run the controller below, add the XML and CSV modules to your application’s `build.gradle.kts`.

```kotlin
dependencies {
    implementation("tools.jackson.dataformat:jackson-dataformat-xml")
    implementation("tools.jackson.dataformat:jackson-dataformat-csv")
}
```

```kotlin
import org.vaxcer.web.annotation.*
import org.vaxcer.web.http.MediaType

data class User(val id: Long, val name: String)

@Controller
@RequestMapping("/users")
class UserController(private val users: UserService) {
    @GetMapping("/{id}")
    @Produces(MediaType.APPLICATION_XML)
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

To use XML, YAML, CSV, CBOR, or Smile, add its Jackson module to your application. Omit the version. The Jackson BOM that vaxcer brings in supplies it.

| Format | Media types | Return type | Dependency to add |
|---|---|---|---|
| JSON | `application/json`, types ending in `+json` | Object | None |
| XML | `application/xml`, `text/xml`, types ending in `+xml` | Object | `tools.jackson.dataformat:jackson-dataformat-xml` |
| YAML | `application/yaml`, `application/x-yaml`, `text/yaml` | Object | `tools.jackson.dataformat:jackson-dataformat-yaml` |
| CSV | `text/csv` | Object or collection of objects | `tools.jackson.dataformat:jackson-dataformat-csv` |
| CBOR | `application/cbor` | Object | `tools.jackson.dataformat:jackson-dataformat-cbor` |
| Smile | `application/x-jackson-smile` | Object | `tools.jackson.dataformat:jackson-dataformat-smile` |
| Plain text | `text/plain` | Number, Boolean, enum, UUID, date, or time | None |
| HTML, JavaScript, CSS, SVG, and others | Any type | `String` | None |
| Images, PDF, and others | Any type | `ByteArray`, `Path`, `File` | None |
| [HTML template](./templates) | `text/html` | `View` | A template engine |
| NDJSON, SSE | See [Streaming](./streaming#responses) | `Flow<T>` | None |

The server treats a `String`, `ByteArray`, or file as a finished body and does not convert it. The server sends strings as UTF-8. For example, a handler that returns a string with `@Produces(MediaType.TEXT_HTML)` sends `Content-Type: text/html; charset=UTF-8`. The server skips the charset parameter for SSE, raw bytes, and files.

The application fails to start if the declared return type cannot be written in a format listed in `@Produces`. For `Any` or `ResponseEntity<*>`, the server checks the body type when it handles the request.

## CSV {#csv}

The built-in CSV writer uses UTF-8 by default. To use another charset, set the `charset` parameter in `@Produces`, for example `@Produces("text/csv; charset=EUC-KR")`. If the charset cannot represent a character, the writer replaces it with a substitute such as `?` and does not report an error. For example, `김똠` becomes `김?` in EUC-KR. Use UTF-8 if you must preserve the original values.

By default, a [native image](./native-image) includes only UTF-8, UTF-16, US-ASCII, ISO-8859-1, and the default charset of the build environment. If you set a charset that the image does not include, such as EUC-KR, the server returns 500. To use such a charset, add this build option to `build.gradle.kts`. It includes every charset in the JDK, so the executable can be larger.

```kotlin
graalvmNative {
    binaries.named("main") {
        buildArgs.add("-H:+AddAllCharsets")
    }
}
```

The first line contains the column names. Columns come from the properties of the return type, so an empty list still sends the header line. A nested object becomes columns such as `address.city`. A list of plain values becomes one cell separated by semicolons.

```kotlin
data class Address(val city: String, val zip: String?)
data class Contact(val name: String, val address: Address?, val tags: List<String>)
```

```csv
name,address.city,address.zip,tags
Kim,Seoul,,a;b
Lee,,,
```

Lists of objects, `Map` properties, and types that refer to themselves have no fixed set of columns. The application fails to start if you declare `text/csv` for a type with such a property.

If a value supplied by a user starts with `=`, `+`, `-`, or `@`, a spreadsheet application can run it as a formula. If people open your CSV in a spreadsheet, register this Vaxel. It puts an apostrophe (`'`) in front of such text. Numbers stay unchanged.

```kotlin
@Configuration
class CsvConfig {
    @Vaxel
    fun csvWriter(): MessageBodyWriter = CsvBodyWriter(escapeFormulas = true)
}
```

This setting applies when the writer converts objects to CSV. The default is `false` because a program that reads the CSV would see `'+8210...` instead of `+8210...`.

## How the format is chosen {#precedence}

1. The `Content-Type` set on a `ResponseEntity`
2. `@Produces` on the method
3. `@Produces` on the class
4. The default format of the return type

Set the header to choose a format at run time.

```kotlin
@GetMapping("/{id}/export")
suspend fun export(@PathVariable id: Long): ResponseEntity<User> =
    ResponseEntity.ok(users.get(id)).header("Content-Type", users.exportFormat(id))
```

If the object cannot be written in the format named by the header, the server returns 500 and logs the cause. `@Produces` does not apply to a returned `HttpResponse`.

A class-level `@Produces` does not apply to error responses. To change an error format, annotate the `@ExceptionHandler` method with `@Produces`.

## Select with Accept {#accept}

When `@Produces` lists several formats, the server uses the most specific matching range in `Accept` to find the `q` weight for each format. It sends the format with the highest weight. For the JSON and CSV handler above, `Accept: application/json;q=0.1, */*;q=0.5` gives JSON a weight of 0.1 and CSV a weight of 0.5, so the server sends CSV.

Ties follow the order in `Accept`. If the same range matches several formats, their order in `@Produces` decides. When `Accept` is missing or no format has a positive weight, the server uses the first format in `@Produces`. The server includes `Accept` in `Vary` unless `Vary` is already `*`.

```sh
curl -H 'Accept: text/csv' http://localhost:8080/users
```

```csv
id,name
1,Kim
2,Lee
```

Without `@Produces`, or with a single format, the server does not use `Accept` to choose the format of an object.

## Files {#files}

Return a `Path` or `File` to send the file's contents. The extension determines the `Content-Type`. Call `attachment` with a file name to make the browser save the file.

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

- The server compresses and sends the archive in chunks, so it does not hold a large file in memory. The block runs on the blocking worker pool.
- The server sends the status before running the ZIP block. If the block throws, the server closes the connection on HTTP/1.1 or just the affected stream on HTTP/2 and HTTP/3. Finish lookups and checks before calling `zip` to report failures with an HTTP status.
- Use a relative entry name such as `reports/invoice.pdf`, with `/` as the separator. Empty path segments and the segments `.` and `..` are invalid.

## Request bodies {#request-body}

List the accepted formats in `@Consumes`. The server then reads `@RequestBody` according to the request's `Content-Type`. It can read XML, YAML, CBOR, and Smile with [the same dependencies](#formats).

Add this method to the `UserController` above. `POST /users` reads JSON or XML and returns the created user as JSON.

```kotlin
@PostMapping
@Consumes(MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML)
suspend fun create(@RequestBody user: User): User = users.create(user)
```

```sh
curl -H 'Content-Type: application/xml' -d '<User><id>1</id><name>Kim</name></User>' http://localhost:8080/users
```

- A format that is not listed returns 415. Malformed input returns 400.
- A request without a `Content-Type` is read as the first listed format.
- Without `@Consumes`, objects are read from JSON only. Handlers that take a `String` or `ByteArray` read the text or bytes directly.
- `@Consumes` on a method replaces the one on its class. It also applies to `String` and `ByteArray` bodies.
- XML external entities and DTD entities are not expanded.
- CSV bodies are not converted to objects. Accept a `String` or `Flow<String>` and parse it yourself.

## Add a format or replace a mapper {#custom}

Register a `JacksonBodyCodec` Vaxel for any format with a Jackson mapper. It applies to both requests and responses. If you give it the media types of a built-in format, it replaces the built-in mapper. This configuration omits `null` fields from XML.

```kotlin
@Configuration
class XmlConfig {
    @Vaxel
    fun xmlCodec(): JacksonBodyCodec = JacksonBodyCodec(
        XmlMapper.builder()
            .addModule(KotlinModule.Builder().build())
            .changeDefaultPropertyInclusion { it.withValueInclusion(JsonInclude.Include.NON_NULL) }
            .build(),
        MediaType.APPLICATION_XML, MediaType.TEXT_XML,
    )
}
```

The [`JsonMapper` configuration](./json#json-mapper) applies only to JSON.

For any other conversion, implement `MessageBodyWriter` for responses or `MessageBodyReader` for requests. This example writes a `Contact` as a vCard.

```kotlin
@Component
class VCardWriter(private val cards: VCardFormatter) : MessageBodyWriter {
    override val mediaTypes = listOf("text/vcard")
    override fun supports(type: KType) = type.classifier == Contact::class
    override fun write(value: Any, type: KType, contentType: String): ByteArray =
        cards.format(value as Contact).toByteArray()
}
```

If several writers support the same format and type, the one with the lowest [`@Order`](./di) value applies. To change JSON encoding, register a `JsonCodec` Vaxel. The application fails to start if a `MessageBodyWriter` or `MessageBodyReader` declares a JSON media type.
