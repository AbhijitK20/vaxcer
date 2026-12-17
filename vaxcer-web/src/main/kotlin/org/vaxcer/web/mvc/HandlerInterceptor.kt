package org.vaxcer.web.mvc

import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpResponse
import kotlin.reflect.KClass
import kotlin.reflect.KFunction
import kotlin.reflect.full.findAnnotation

/**
 * Wraps controller handler invocation. It runs after routing, when [HandlerInfo] identifies the handler.
 * Use the handler's annotations to apply policies such as authorization. Use [WebFilter][org.vaxcer.web.filter.WebFilter] for processing before routing.
 * Register interceptors as Vaxels and set their order using `@Order` or `Ordered`.
 *
 * Interceptors apply only to controller routes. Lambda DSL routes bypass them.
 */
public fun interface HandlerInterceptor {
    public suspend fun intercept(request: HttpRequest, handler: HandlerInfo, chain: HandlerChain): HttpResponse

    /** Runs once per handler during startup. Return false to exclude that handler. */
    public fun appliesTo(handler: HandlerInfo): Boolean = true
}

public fun interface HandlerChain {
    public suspend fun proceed(request: HttpRequest): HttpResponse
}

public class HandlerInfo internal constructor(
    public val controller: Any,
    public val function: KFunction<*>,
    public val path: String,
) {
    public val controllerType: KClass<*> get() = controller::class

    /** Looks for the annotation on the method first, then its declaring class. */
    public inline fun <reified A : Annotation> findAnnotation(): A? =
        function.findAnnotation<A>() ?: controllerType.findAnnotation<A>()

    override fun toString(): String = "${controllerType.simpleName}.${function.name}()"
}
