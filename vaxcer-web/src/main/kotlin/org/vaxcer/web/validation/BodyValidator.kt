package org.vaxcer.web.validation

import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpStatus

/**
 * Validates `@Valid @RequestBody` parameters. The default implementation is registered when hibernate-validator is on the classpath.
 * Register a [BodyValidator] Vaxel to override the default.
 */
public fun interface BodyValidator {
    /** Returns an empty list when validation succeeds. */
    public fun validate(value: Any): List<FieldError>
}

public class FieldError(public val field: String, public val message: String) {
    override fun toString(): String = "$field: $message"
}

/** Validation failure (400). The default error response includes an `errors` array. */
public class ValidationException(public val errors: List<FieldError>) :
    ResponseStatusException(HttpStatus.BAD_REQUEST, "Request validation failed")
