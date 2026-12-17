package org.vaxcer.core

import org.vaxcer.core.container.VaxelContainer
import java.util.ServiceLoader

/**
 * An extension module, such as `vaxcer-data`, that the framework loads from the classpath at startup.
 * Register the implementation class in `META-INF/services/org.vaxcer.core.VaxcerModule`.
 *
 * Modules typically read `container.environment` and register fallback Vaxels.
 * A user-defined Vaxel of the same type replaces the fallback.
 */
public interface VaxcerModule {
    public val name: String

    public fun configure(container: VaxelContainer)

    public companion object {
        public fun discover(classLoader: ClassLoader = Thread.currentThread().contextClassLoader ?: VaxcerModule::class.java.classLoader): List<VaxcerModule> =
            ServiceLoader.load(VaxcerModule::class.java, classLoader).toList().sortedBy { it.name }
    }
}
