package org.vaxcer.web.error

import org.vaxcer.web.http.HttpMethod
import org.vaxcer.web.http.HttpStatus

/**
 * Returns [status] when thrown. The response exposes [reason] to the client in the message field.
 */
public open class ResponseStatusException(
    public val status: HttpStatus,
    public val reason: String? = null,
    cause: Throwable? = null,
) : RuntimeException(reason ?: status.toString(), cause)

/** A request value could not be bound to a handler parameter (400). */
public class BindingException(reason: String, cause: Throwable? = null) :
    ResponseStatusException(HttpStatus.BAD_REQUEST, reason, cause)

public class MethodNotAllowedException(public val allowed: Set<HttpMethod>) :
    ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED)
