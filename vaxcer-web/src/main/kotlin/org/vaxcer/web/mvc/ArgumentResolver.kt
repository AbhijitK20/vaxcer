package org.vaxcer.web.mvc

import org.vaxcer.web.http.HttpRequest

/**
 * Supplies values for handler parameters. Resolvers registered as Vaxels take precedence over the built-in resolver.
 *
 * [binderFor] runs once per parameter at startup. Only the returned [ArgumentBinder] runs for each request.
 */
public fun interface ArgumentResolver {
    /** Returns null for parameters this resolver does not handle. */
    public fun binderFor(parameter: MethodParameter): ArgumentBinder?
}

public fun interface ArgumentBinder {
    /** Throws [org.vaxcer.web.error.BindingException] if the binder cannot supply a value. */
    public suspend fun bind(request: HttpRequest): Any?

    public companion object {
        /** Signals that a parameter should use its declared default. */
        public val Missing: Any = object {
            override fun toString() = "Missing"
        }
    }
}
