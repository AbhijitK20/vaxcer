package org.vaxcer.web.routing

/** Allows optional modules to register endpoints. The router applies the same duplicate checks to these routes. */
public fun interface RouteContributor {
    public fun register(routes: RoutesBuilder)

    /** Called once by runVaxcer after all routes are registered and before the server binds. */
    public fun afterRoutesRegistered() {}
}
