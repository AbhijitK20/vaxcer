package org.vaxcer.core

/**
 * Binds properties under [prefix] to the primary constructor. Component scanning registers the resulting Vaxel.
 *
 * ```
 * @ConfigurationProperties("payment")
 * data class PaymentProperties(
 *     val apiUrl: String,                 // payment.api-url (required)
 *     val timeout: Duration = 3.seconds,  // payment.timeout (optional)
 *     val retry: Retry = Retry(),         // payment.retry.max-attempts ...
 * )
 * ```
 * `api-url`, `apiUrl`, and `API_URL` identify the same property.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@Component
public annotation class ConfigurationProperties(val prefix: String)

/**
 * Injects a property into a constructor parameter. Use `${key}` or `${key:default}`, alone or inside a string.
 * ```
 * class Greeter(@Value("\${app.greeting:hello}") val greeting: String)
 * ```
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class Value(val expression: String)

/**
 * Registers the Vaxel if any profile expression matches. `!prod` matches when `prod` is inactive.
 * Apply this annotation to a class or an `@Vaxel` method.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class Profile(vararg val value: String)

/**
 * Registers the Vaxel when the property matches.
 * An empty [havingValue] matches any present value other than `false`. [matchIfMissing] controls the result for a missing key.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
public annotation class ConditionalOnProperty(
    val name: String,
    val havingValue: String = "",
    val matchIfMissing: Boolean = false,
)
