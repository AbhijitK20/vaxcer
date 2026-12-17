package org.vaxcer.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.slf4j.MDCContext
import kotlinx.coroutines.withContext
import org.slf4j.MDC

/** MDC key for the request ID. Use `%X{requestId}` in the log pattern. */
public const val REQUEST_ID_MDC_KEY: String = "requestId"

/**
 * Runs [block] with [entries] added to the MDC across coroutine thread switches.
 *
 * A direct `MDC.put` in a coroutine can lose its value after the next suspension.
 * ```
 * withLoggingContext("userId" to user.id) {
 *     log.info("Order created") // ... userId=42
 * }
 * ```
 */
public suspend fun <T> withLoggingContext(vararg entries: Pair<String, String>, block: suspend CoroutineScope.() -> T): T {
    val current = MDC.getCopyOfContextMap().orEmpty()
    return withContext(MDCContext(current + entries), block)
}
