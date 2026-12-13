package io.vaxcer

import io.vaxcer.core.container.VaxelObserver
import io.vaxcer.web.http.HttpMethod
import io.vaxcer.web.routing.Route
import io.vaxcer.web.routing.RouteMatch

/** Optional startup diagnostics. Install as the container observer during module configuration. */
public interface ApplicationObserver : VaxelObserver {
    /** Modules discovered by the launcher and direct builder overrides, without their values. */
    public fun configured(modules: List<String>, builderKeys: Set<String>)

    /** The real matcher, after all routes have been added. Matching does not run a handler. */
    public fun routesRegistered(
        routes: List<Route>,
        match: (HttpMethod, String) -> RouteMatch,
        handlerCount: Int,
        generatedHandlerCount: Int,
    )
}
