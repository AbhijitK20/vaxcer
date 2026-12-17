package org.vaxcer.data.komapper

import org.vaxcer.core.VaxcerModule
import org.vaxcer.core.container.InjectionPoint
import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.container.VaxelDefinition
import org.vaxcer.data.DatabaseClient

public class KomapperModule : VaxcerModule {
    override val name: String = "data-komapper"

    override fun configure(container: VaxelContainer) {
        if (container.environment["vaxcer.data.datasource.url"] == null) return
        container.register(VaxelDefinition("komapperAdapter", KomapperAdapter::class, fallback = true, source = "vaxcer-data-komapper") { resolver ->
            KomapperAdapter(resolver.resolve(InjectionPoint(DatabaseClient::class))!!)
        })
    }
}
