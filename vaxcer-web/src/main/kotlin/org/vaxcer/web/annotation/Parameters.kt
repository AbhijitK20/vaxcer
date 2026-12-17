package org.vaxcer.web.annotation

import org.vaxcer.web.http.HttpHeader

/** Binds a path variable. Set [strict] to require decimal integer input or an exact enum name. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class PathVariable(val name: String = "", val strict: Boolean = false)

/**
 * Binds a query parameter. A nullable parameter or one with a default value is optional.
 * Set [strict] to require decimal integer input or an exact enum name for each value.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class RequestParam(val name: String = "", val strict: Boolean = false)

/** Customizes the default and maximum size of a [org.vaxcer.core.pagination.PageRequest] parameter. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class Pagination(val defaultSize: Int = 20, val maxSize: Int = 100)

/** Binds a header by its string name or [HttpHeader]. Omit both to infer a name such as `x-revision` from `xRevision`. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class RequestHeader(val name: String = "", val header: HttpHeader = HttpHeader.PARAMETER_NAME)

private val HEADER_WORD_BOUNDARY = Regex("([a-z0-9])([A-Z])")

internal fun RequestHeader.resolveName(parameterName: String): String {
    if (header == HttpHeader.PARAMETER_NAME) return name.ifBlank { parameterName.replace(HEADER_WORD_BOUNDARY, "$1-$2").lowercase() }
    require(name.isEmpty()) { "Specify only one of name and header in @RequestHeader" }
    return header.fieldName
}

/** Deserializes the request body. A nullable parameter accepts an empty body. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class RequestBody

/** Binds a request cookie. Uses the parameter name when no name is specified. A nullable parameter or one with a default value is optional. */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class CookieValue(val name: String = "")

/**
 * Binds a field of an `application/x-www-form-urlencoded` or `multipart/form-data` body.
 * A [org.vaxcer.web.http.FilePart] or `List<FilePart>` parameter binds uploaded files. Other types convert the field text.
 * Uses the parameter name when no name is specified. A nullable parameter or one with a default value is optional.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class FormField(val name: String = "")
