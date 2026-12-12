---
description: Bind form fields, save uploaded files, set upload limits, and read forms in lambda routes
---

# Forms and file uploads

In a controller, use `@FormField` to bind fields from an `application/x-www-form-urlencoded` or `multipart/form-data` body. In a lambda route, use `request.form()`.

## Bind form fields and files {#form-fields}

Use `FilePart` for one file or `List<FilePart>` for multiple files with the same field name. This handler chooses a destination from `userId` and returns the uploaded size.

```kotlin
@PostMapping("/avatars")
suspend fun upload(
    @FormField userId: Long,
    @FormField file: FilePart,
    @FormField caption: String? = null,
): String {
    file.transferTo(avatars.pathFor(userId))
    return "saved ${file.size} bytes"
}
```

- The handler receives field text converted to the declared parameter type. [String conversion rules](./controllers#string-conversion)
- If a single value is missing, the handler receives the Kotlin default, or `null` for a nullable parameter without a default. A missing required value returns 400.
- The server returns 415 for an unsupported `Content-Type`, 400 for a malformed body, and 413 for a form with more than 1,000 fields.

## Read and save a file {#file-parts}

`FilePart.filename` contains the name supplied by the client. For example, `filename="report;v2.pdf"` yields `report;v2.pdf`. Validate the name before you use it in a file path.

| Member | Behavior |
|---|---|
| `size` | Size in bytes |
| `suspend fun bytes()` | Reads the whole content into a `ByteArray`. Use another member for a large file |
| `inputStream()` | Opens a stream. Read temporary files off the event loop and close the stream after use |
| `suspend fun transferTo(path)` | Saves the content to the path. Moves a temporary file when possible |

The server deletes temporary files when the handler returns. Call `transferTo` in the handler to keep a file for later use, including in a response stream.

## Set file and request size limits {#file-limits}

A method with a `@FormField` or `Form` parameter reads the request body as a stream. `vaxcer.server.multipart.max-file-size` limits each file, and `max-request-size` limits the entire form body. If you set `vaxcer.server.max-streaming-content-length`, that limit also applies to the entire body.

```toml
[vaxcer.server.multipart]
max-file-size = "100MB"       # Largest file. Default 10MB
max-request-size = "200MB"    # Largest form body. Default 10MB
file-size-threshold = "256KB" # Larger files go to a temporary file
location = "/var/tmp/uploads" # Defaults to java.io.tmpdir
```

- The server returns 413 if one file exceeds `max-file-size` or the entire body exceeds `max-request-size`. If the request's `Content-Length` exceeds the total limit, the server responds before reading the form. Otherwise, it checks both limits as it reads.
- When a streaming route reads `multipart/form-data`, text fields and small files share 10 MiB of memory per request. If reading more file data would exceed this budget or `file-size-threshold`, the server writes that file to a temporary file. If reading more text would exceed the memory budget, the server returns 413.

## Read a form in a lambda route {#lambda-routes}

Call `request.form()` to read the form fields and files. Within one request, later calls reuse the first parse. A lambda route buffers the body by default, so `vaxcer.server.max-content-length` also applies. Enable streaming to accept larger uploads. This route returns the size of the `file` field in bytes.

```kotlin
post("/upload/size", streamingBody = true) { request ->
    val file = request.form().file("file")
        ?: return@post HttpResponse.text("Missing file", HttpStatus.BAD_REQUEST)
    HttpResponse.ok(file.size.toString())
}
```

A buffered route keeps uploaded files in memory. To spool files at `file-size-threshold`, enable streaming as in the example above.

To test an upload, use the `multipart` builder on `TestClient`. [Send a file in a test](./testing#forms-files-and-cookies)
