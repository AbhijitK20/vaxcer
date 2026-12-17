package org.vaxcer.core.container

import org.vaxcer.core.env.Environment
import java.util.ServiceLoader
import kotlin.reflect.KClass
import kotlin.reflect.KType

/** Index for KSP to check named component modules on an application's compile classpath. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class GeneratedVaxelModule(val id: String, val declarations: Array<String>)

/**
 * Vaxel definitions generated at compile time by `vaxcer-ksp`. The processor implements this interface.
 * When a scanned package has generated definitions, the container skips classpath scanning and reflective construction.
 */
public interface GeneratedVaxelRegistry {
    public val components: List<GeneratedComponent>

    /** Binary names of annotated interfaces such as `@HttpClient`. Generated mode uses these names in place of classpath scanning. */
    public val interfaces: List<String> get() = emptyList()

    /** Direct calls grouped by listener class. Unlisted classes use reflective listener discovery. */
    public val listeners: Map<KClass<*>, List<GeneratedEventListener>> get() = emptyMap()
}

public class GeneratedComponent(
    public val packageName: String,
    public val className: String,
    public val definitions: (GeneratedVaxelContext) -> List<VaxelDefinition>,
)

/** Supplies generated code with the same [VaxelSupport] rules used for reflection. */
public class GeneratedVaxelContext internal constructor(public val environment: Environment) {
    public fun profile(vararg profiles: String): Boolean = VaxelSupport.profileMatches(environment, profiles)

    public fun property(name: String, havingValue: String, matchIfMissing: Boolean): Boolean =
        VaxelSupport.propertyMatches(environment, name, havingValue, matchIfMissing)

    public fun <T : Any> vaxel(resolver: VaxelResolver, type: KClass<T>, qualifier: String?, preferredName: String?, description: String): T =
        resolver.resolve(InjectionPoint(type, qualifier, preferredName = preferredName, description = description))!!

    public fun <T : Any> vaxelOrNull(resolver: VaxelResolver, type: KClass<T>, qualifier: String?, preferredName: String?, description: String): T? =
        resolver.resolve(InjectionPoint(type, qualifier, optional = true, preferredName = preferredName, description = description))

    public fun <T : Any> vaxels(resolver: VaxelResolver, type: KClass<T>, qualifier: String?, description: String): List<T> {
        @Suppress("UNCHECKED_CAST")
        return resolver.resolve(InjectionPoint(type, qualifier, multiple = true, description = description)) as List<T>
    }

    public fun value(expression: String, type: KType, description: String): Any? =
        VaxelSupport.value(environment, expression, type, optional = false, description = description)

    public fun <T : Any> properties(prefix: String, type: KClass<T>, name: String): T =
        VaxelSupport.properties(environment, prefix, type, name)

    internal var usedReflection: Boolean = false

    /** Builds definitions reflectively for classes that require it, such as those with private constructors or default arguments. */
    public fun reflective(type: KClass<*>): List<VaxelDefinition> {
        usedReflection = true
        return ReflectiveVaxels(environment).definitionsFor(type)
    }

    public fun reflective(binaryName: String): List<VaxelDefinition> =
        reflective(Class.forName(binaryName, false, Thread.currentThread().contextClassLoader ?: javaClass.classLoader).kotlin)
}

internal object GeneratedRegistries {
    fun load(): List<GeneratedVaxelRegistry> {
        val loader = Thread.currentThread().contextClassLoader ?: GeneratedVaxelRegistry::class.java.classLoader
        return ServiceLoader.load(GeneratedVaxelRegistry::class.java, loader).toList()
    }

    fun inPackages(component: GeneratedComponent, packages: Array<out String>): Boolean = inPackages(component.packageName, packages)

    fun inPackages(packageName: String, packages: Array<out String>): Boolean =
        packages.any { packageName == it || packageName.startsWith("$it.") }

    /** Whether this process runs in a GraalVM native image, where classpath scanning is unavailable. */
    val inNativeImage: Boolean get() = System.getProperty("org.graalvm.nativeimage.imagecode") != null
}
