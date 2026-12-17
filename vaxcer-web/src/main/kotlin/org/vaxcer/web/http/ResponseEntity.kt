package org.vaxcer.web.http

import kotlinx.coroutines.flow.Flow

/**
 * A handler can return this type to set the status and headers. The body follows the usual serialization rules.
 */
public class ResponseEntity<out T>(
    public val body: T?,
    public val status: HttpStatus = HttpStatus.OK,
    public val headers: HttpHeaders = HttpHeaders(),
) {
    public fun header(name: String, value: String): ResponseEntity<T> = apply { headers.add(name, value) }
    public fun header(header: HttpHeader, value: String): ResponseEntity<T> = header(header.fieldName, value)

    /** Adds a `Set-Cookie` header. */
    public fun cookie(cookie: Cookie): ResponseEntity<T> = header(HttpHeader.SET_COOKIE, cookie.toSetCookieHeader())

    /** Sets `Content-Disposition` so that a browser downloads the body as [fileName]. */
    public fun attachment(fileName: String): ResponseEntity<T> = apply { headers[HttpHeader.CONTENT_DISPOSITION] = attachmentHeader(fileName) }

    public companion object {
        public fun <T> ok(body: T): ResponseEntity<T> = ResponseEntity(body)

        public fun <T> created(location: String, body: T? = null): ResponseEntity<T> =
            ResponseEntity(body, HttpStatus.CREATED, HttpHeaders.of(HttpHeaders.LOCATION to location))

        /**
         * Streams a ZIP archive that a browser saves as [fileName]. [block] runs on the blocking worker pool while the response is sent.
         * The status is already sent at that point, so an exception in [block] closes the connection.
         */
        public fun zip(fileName: String, block: suspend ZipWriter.() -> Unit): ResponseEntity<Flow<ByteArray>> =
            ok(zipStream(block)).header(HttpHeader.CONTENT_TYPE, MediaType.APPLICATION_ZIP).attachment(fileName)

        public fun noContent(): ResponseEntity<Nothing> = ResponseEntity(null, HttpStatus.NO_CONTENT)

        public fun <T> status(status: HttpStatus, body: T? = null): ResponseEntity<T> = ResponseEntity(body, status)
    }
}

/** RFC 6266: an ASCII `filename` for old clients and a UTF-8 `filename*` that takes precedence. */
private fun attachmentHeader(fileName: String): String {
    val ascii = fileName.map { if (it in ' '..'~' && it !in "\"\\%") it else '_' }.joinToString("")
    val encoded = fileName.toByteArray(Charsets.UTF_8).joinToString("") { byte ->
        val char = (byte.toInt() and 0xFF).toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") char.toString() else "%%%02X".format(char.code)
    }
    return "attachment; filename=\"$ascii\"; filename*=UTF-8''$encoded"
}
