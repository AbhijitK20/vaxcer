---
description: Serve static files from the classpath or a directory, with cache headers, range requests, precompressed files, and path rules
---

# Static files

Files in `src/main/resources/static` are served without configuration. `static/index.html` answers at `/`, and `static/css/site.css` at `/css/site.css`.

```toml
[vaxcer.static]
enabled = true
locations = ["classpath:static", "file:/var/www/uploads"]
path = "/"
cache-control = "max-age=3600"
precompressed = true
```

| Key | Default | Behavior |
|---|---|---|
| `enabled` | `true` | Whether to serve static files |
| `locations` | `["classpath:static"]` | Where to look for files. `classpath:` names a classpath directory, and `file:` names a file system directory. The server checks them in order. |
| `path` | `/` | URL path where static files start. With `/assets`, a request for `/assets/app.js` looks for `app.js`. |
| `cache-control` | none | `Cache-Control` value for static responses |
| `precompressed` | `false` | Serve a `.br` or `.gz` file from the same location when the client accepts it |

## Rules

- Registered routes take precedence. Only a GET or HEAD request that matches no route looks for a static file. If no file matches either, the response is 404.
- A request for a directory path, such as `/` or `/docs/`, serves the `index.html` in that directory.
- The file extension sets `Content-Type`. An unknown extension gets `application/octet-stream`.
- The server sends `Last-Modified` when the source provides a modification time. When both size and modification time are known, it uses them to generate an `ETag`.
- The server checks the tags in all `If-None-Match` header lines. If any tag matches the file’s `ETag`, it returns 304. With `If-None-Match: *`, an existing file gets a 304 response even if it has no `ETag`.
- The server checks `If-Modified-Since` only when `If-None-Match` is absent. It returns 304 if the file was last modified at or before the specified time.
- The server streams files larger than 1 MiB (1,048,576 bytes) and files of unknown size.

## Range requests

For a file of known size, the server sends `Accept-Ranges: bytes` and handles the `Range` header of a GET request. Video players and download managers use this to seek or resume.

| Request | Response |
|---|---|
| `Range: bytes=0-1023` | 206 with the first 1,024 bytes and `Content-Range: bytes 0-1023/<size>` |
| `Range: bytes=1024-` | 206 from byte 1,024 to the end |
| `Range: bytes=-512` | 206 with the last 512 bytes |
| A start at or past the file size | 416 with `Content-Range: bytes */<size>` |
| Several ranges or a malformed value | 200 with the whole file |

With `If-Range`, the range applies only if the value equals the current `ETag` or `Last-Modified`. Use a strong `ETag` for this check. A weak tag or a value that does not match yields 200 with the whole file.

## Precompressed files

With `precompressed = true`, the server serves files compressed at build time. For a request for `app.js` with `Accept-Encoding: br`, it sends `app.js.br` if that file is in the same location. For `gzip`, it looks for `app.js.gz`.

- The response has `Content-Encoding` and the original file's `Content-Type`. It also has `Vary: Accept-Encoding` so that caches keep one response per encoding.
- If the client accepts both, the server picks the one with the higher `q` value, or the one listed first if they are equal.
- Without the original file, the request returns 404 even if a compressed file exists.
- Responses with a precompressed file do not support range requests.

A native image includes files under `static/` on the classpath. To use another classpath location, see [Native images](./native-image#limitations).

## Security

- A path with a `.` or `..` segment, a backslash, or a NUL character returns 404. In a `file:` location, the server also refuses a symbolic link that leads outside the location.
- Static responses do not go through [route access rules](./security). With the security module enabled, anyone can still read files in a static location. Serve files that need authentication from a controller.
- Put only public files in a `file:` location. If you point it at an upload directory, HTML that users upload opens on your site's origin.
