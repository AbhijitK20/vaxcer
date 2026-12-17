package org.vaxcer.web.http

public class HttpStatus(public val code: Int, public val reason: String) {
    init {
        require(code in 100..599) { "Invalid HTTP status code: $code" }
    }

    public val isError: Boolean get() = code >= 400

    override fun equals(other: Any?): Boolean = other is HttpStatus && other.code == code
    override fun hashCode(): Int = code
    override fun toString(): String = "$code $reason"

    public companion object {
        public val OK: HttpStatus get() = StandardHttpStatus.OK.httpStatus
        public val CREATED: HttpStatus get() = StandardHttpStatus.CREATED.httpStatus
        public val ACCEPTED: HttpStatus get() = StandardHttpStatus.ACCEPTED.httpStatus
        public val NO_CONTENT: HttpStatus get() = StandardHttpStatus.NO_CONTENT.httpStatus
        public val MOVED_PERMANENTLY: HttpStatus get() = StandardHttpStatus.MOVED_PERMANENTLY.httpStatus
        public val FOUND: HttpStatus get() = StandardHttpStatus.FOUND.httpStatus
        public val NOT_MODIFIED: HttpStatus get() = StandardHttpStatus.NOT_MODIFIED.httpStatus
        public val BAD_REQUEST: HttpStatus get() = StandardHttpStatus.BAD_REQUEST.httpStatus
        public val UNAUTHORIZED: HttpStatus get() = StandardHttpStatus.UNAUTHORIZED.httpStatus
        public val FORBIDDEN: HttpStatus get() = StandardHttpStatus.FORBIDDEN.httpStatus
        public val NOT_FOUND: HttpStatus get() = StandardHttpStatus.NOT_FOUND.httpStatus
        public val METHOD_NOT_ALLOWED: HttpStatus get() = StandardHttpStatus.METHOD_NOT_ALLOWED.httpStatus
        public val CONFLICT: HttpStatus get() = StandardHttpStatus.CONFLICT.httpStatus
        public val PAYLOAD_TOO_LARGE: HttpStatus get() = StandardHttpStatus.PAYLOAD_TOO_LARGE.httpStatus
        public val UNSUPPORTED_MEDIA_TYPE: HttpStatus get() = StandardHttpStatus.UNSUPPORTED_MEDIA_TYPE.httpStatus
        public val UNPROCESSABLE_ENTITY: HttpStatus get() = StandardHttpStatus.UNPROCESSABLE_ENTITY.httpStatus
        public val INTERNAL_SERVER_ERROR: HttpStatus get() = StandardHttpStatus.INTERNAL_SERVER_ERROR.httpStatus
        public val NOT_IMPLEMENTED: HttpStatus get() = StandardHttpStatus.NOT_IMPLEMENTED.httpStatus
        public val SERVICE_UNAVAILABLE: HttpStatus get() = StandardHttpStatus.SERVICE_UNAVAILABLE.httpStatus

        public fun valueOf(code: Int): HttpStatus = StandardHttpStatus.find(code) ?: HttpStatus(code, "Unknown")
    }
}
