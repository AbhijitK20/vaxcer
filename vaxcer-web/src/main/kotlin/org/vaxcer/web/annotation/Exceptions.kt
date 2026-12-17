package org.vaxcer.web.annotation

import org.vaxcer.core.Component
import kotlin.reflect.KClass

/**
 * Converts exceptions into responses. A handler in a controller applies to that controller. A handler in [ControllerAdvice] applies globally.
 *
 * When [value] is empty, the exception parameter determines the type. The closest matching exception type takes precedence.
 * Parameters can accept the exception, `HttpRequest`, `HttpHeaders`, or `RequestContext`.
 * Return values follow the same rules as controller responses. Use `@ResponseStatus` or `ResponseEntity` to set the status.
 *
 * Only handlers that explicitly declare a [ResponseStatusException][org.vaxcer.web.error.ResponseStatusException] subtype or the base type handle framework 4xx errors.
 * For example, `@ExceptionHandler fun all(e: Exception)` leaves 404 responses to the framework.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class ExceptionHandler(vararg val value: KClass<out Throwable>)

/** A Vaxel containing [ExceptionHandler] methods that apply to all controllers. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@Component
public annotation class ControllerAdvice(val name: String = "")
