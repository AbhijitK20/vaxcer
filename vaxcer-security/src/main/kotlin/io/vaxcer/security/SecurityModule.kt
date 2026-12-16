package io.vaxcer.security

import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.InjectionPoint
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.web.routing.RouteAccess

public class SecurityModule : VaxcerModule {
    override val name: String = "security"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (environment.property<Boolean>("vaxcer.session.enabled") == true) {
            container.register(VaxelDefinition("inMemorySessionStore", InMemorySessionStore::class, fallbackFor = SessionStore::class, source = "vaxcer-security") {
                InMemorySessionStore()
            })
            container.register(VaxelDefinition("sessionFilter", SessionFilter::class, source = "vaxcer-security") { resolver ->
                SessionFilter(environment.bind<SessionProperties>("vaxcer.session"), resolver.resolve(InjectionPoint(SessionStore::class))!!)
            })
        }
        if (environment.property<Boolean>("vaxcer.security.enabled") != true) return
        container.register(VaxelDefinition("jwtRouteAccess", JwtRouteAccess::class, fallbackFor = RouteAccess::class, source = "vaxcer-security") {
            JwtRouteAccess(environment.bind<SecurityProperties>("vaxcer.security"))
        })
    }
}
