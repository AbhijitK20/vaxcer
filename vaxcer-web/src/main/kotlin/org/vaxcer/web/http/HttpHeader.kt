package org.vaxcer.web.http

/** Standard HTTP header names. Use a string for a custom header. */
public enum class HttpHeader(private val wireName: String?) {
    ACCEPT(HttpHeaders.ACCEPT),
    ACCEPT_ENCODING("Accept-Encoding"),
    ACCEPT_LANGUAGE("Accept-Language"),
    ALLOW(HttpHeaders.ALLOW),
    AUTHORIZATION("Authorization"),
    CACHE_CONTROL("Cache-Control"),
    CONTENT_DISPOSITION("Content-Disposition"),
    CONTENT_ENCODING("Content-Encoding"),
    CONTENT_LENGTH(HttpHeaders.CONTENT_LENGTH),
    CONTENT_TYPE(HttpHeaders.CONTENT_TYPE),
    COOKIE("Cookie"),
    ETAG("ETag"),
    HOST("Host"),
    IF_NONE_MATCH("If-None-Match"),
    LOCATION(HttpHeaders.LOCATION),
    ORIGIN("Origin"),
    RETRY_AFTER("Retry-After"),
    SET_COOKIE("Set-Cookie"),
    USER_AGENT("User-Agent"),
    VARY("Vary"),
    WWW_AUTHENTICATE("WWW-Authenticate"),

    /** Uses the string or parameter name specified by `@RequestHeader`. */
    PARAMETER_NAME(null);

    public val fieldName: String
        get() = requireNotNull(wireName) { "PARAMETER_NAME is only valid in @RequestHeader" }
}
