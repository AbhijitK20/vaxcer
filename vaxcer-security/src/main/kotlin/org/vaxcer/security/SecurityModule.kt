package org.vaxcer.security

import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.web.routing.RouteAccess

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
        if (environment.property<Boolean>("vaxcer.csrf.enabled") == true) {
            val properties = environment.bind<CsrfProperties>("vaxcer.csrf")
            check(properties.tokenStore != CsrfTokenStore.SESSION || environment.property<Boolean>("vaxcer.session.enabled") == true) {
                "vaxcer.csrf.token-store = \"SESSION\" requires vaxcer.session.enabled = true. Enable sessions or use token-store = \"COOKIE\""
            }
            container.register(VaxelDefinition("csrfFilter", CsrfFilter::class, source = "vaxcer-security") { CsrfFilter(properties) })
        }
        if (environment.property<Boolean>("vaxcer.security.enabled") != true) return
        container.register(VaxelDefinition("jwtRouteAccess", JwtRouteAccess::class, fallbackFor = RouteAccess::class, source = "vaxcer-security") {
            JwtRouteAccess(environment.bind<SecurityProperties>("vaxcer.security"))
        })
    }
}
