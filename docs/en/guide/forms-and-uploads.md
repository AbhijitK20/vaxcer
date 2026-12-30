---
description: Bind form fields, save uploaded files, set upload limits, and read forms in lambda routes
---

# Forms and file uploads

To receive the fields and files of an `application/x-www-form-urlencoded` or `multipart/form-data` body, use `@FormField` in a controller or `request.form()` in a lambda route.

## Bind form fields and files {#form-fields}

Use `FilePart` for one file or `List<FilePart>` for multiple files with the same field name. This handler chooses a destination from `userId` and returns the uploaded size.

```kotlin
import org.vaxcer.web.annotation.FormField
import org.vaxcer.web.annotation.PostMapping
import org.vaxcer.web.http.FilePart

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

- Field text is converted to the declared parameter type by the [string conversion rules](./controllers#string-conversion).
- If a single value is missing, the handler receives the Kotlin default, or `null` for a nullable parameter without a default. A missing required value returns 400.
- The server returns 415 for an unsupported `Content-Type`, 400 for a malformed body, and 413 for a form with more than 1,000 fields and files in total.

## Read and save a file {#file-parts}

`FilePart.filename` contains the name supplied by the client. For example, `filename="report;v2.pdf"` yields `report;v2.pdf`. Validate the name before you use it in a file path.

| Member | Behavior |
|---|---|
| `size` | Size in bytes |
| `suspend fun bytes()` | Reads the whole content into a `ByteArray`. Use another member for a large file. |
| `inputStream()` | Opens a stream that reads the content. Read it off the event loop and close it. |
| `suspend fun transferTo(path)` | Saves the content to the path. Overwrites a file that is already there. |

The server deletes temporary files when the handler returns. Call `transferTo` in the handler to keep a file for later use, including in a response stream.

## Set file and request size limits {#file-limits}

A method with a `@FormField` or `Form` parameter reads the request body as a stream. In `vaxcer.server.multipart`, limit the size of each file with `max-file-size` and the size of the entire form body with `max-request-size`. If you set `vaxcer.server.max-streaming-content-length`, that limit also applies to the entire body.

```toml
[vaxcer.server.multipart]
max-file-size = "100MB"       # Largest file. Default 10MB
max-request-size = "200MB"    # Largest form body. Default 10MB
file-size-threshold = "256KB" # Larger files go to a temporary file. Default 256KB
location = "/var/tmp/uploads" # Defaults to java.io.tmpdir
```

- The server returns 413 if either limit is exceeded. If the request's `Content-Length` exceeds the total limit, the server responds without reading the body.
- The text fields and small files of a `multipart/form-data` body share 10 MiB of memory per request. If a file exceeds this budget or `file-size-threshold`, the server writes that file to a temporary file. If text fields exceed the memory budget, the server returns 413.

## Read a form in a lambda route {#lambda-routes}

Call `request.form()` to read the form fields and files. By default, a lambda route holds the whole body in memory, including uploaded files, and `vaxcer.server.max-content-length` (10MB by default) also applies. To accept large files or use temporary files, register the route with `streamingBody = true`.

This route returns the size of the `file` field in bytes.

```kotlin
post("/upload/size", streamingBody = true) { request ->
    val file = request.form().file("file")
        ?: return@post HttpResponse.text("Missing file", HttpStatus.BAD_REQUEST)
    HttpResponse.ok(file.size.toString())
}
```

To test an upload, use [`multipart` on `TestClient`](./testing#forms-files-and-cookies).
