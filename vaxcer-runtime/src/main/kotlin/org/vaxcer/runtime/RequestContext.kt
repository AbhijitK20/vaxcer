package org.vaxcer.runtime

import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Context for the lifetime of one request.
 *
 * Coroutines can resume on a different thread after suspension.
 * A [CoroutineContext] element carries the request context across those thread switches.
 */
public class RequestContext(
    public val requestId: String,
) : AbstractCoroutineContextElement(Key) {

    private val attributes = ConcurrentHashMap<String, Any>()

    public operator fun get(name: String): Any? = attributes[name]

    public operator fun set(name: String, value: Any) {
        attributes[name] = value
    }

    public fun remove(name: String): Any? = attributes.remove(name)

    override fun toString(): String = "RequestContext($requestId)"

    public companion object Key : CoroutineContext.Key<RequestContext>
}

/** The current coroutine's [RequestContext], or null outside request handling. */
@Suppress("DEPRECATION")
public suspend fun currentRequestContextOrNull(): RequestContext? = coroutineContext[RequestContext]

/** The current coroutine's [RequestContext]. Throws if the coroutine is not handling a request. */
public suspend fun currentRequestContext(): RequestContext =
    currentRequestContextOrNull() ?: error("The current coroutine is not handling a request")
