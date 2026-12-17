package org.vaxcer.core.container

import kotlin.reflect.KClass

/**
 * Describes how to create a Vaxel. Reflection and compile-time generation produce the same definition type.
 */
public class VaxelDefinition(
    public val name: String,
    public val type: KClass<*>,
    public val primary: Boolean = false,
    /** A framework default that a user-defined Vaxel of the same type can replace. */
    public val fallback: Boolean = false,
    /** Describes the source of this definition in error messages. */
    public val source: String = type.qualifiedName ?: type.toString(),
    public val factory: (VaxelResolver) -> Any,
) {
    internal var fallbackType: KClass<*> = type
        private set

    /** Omits this fallback when a user-defined Vaxel provides [fallbackFor]. */
    public constructor(
        name: String,
        type: KClass<*>,
        fallbackFor: KClass<*>,
        source: String,
        factory: (VaxelResolver) -> Any,
    ) : this(name, type, fallback = true, source = source, factory = factory) {
        fallbackType = fallbackFor
    }

    override fun toString(): String = "'$name' ($source)"
}

/** Looks up dependencies for a Vaxel factory. */
public interface VaxelResolver {
    public fun <T : Any> resolve(point: InjectionPoint<T>): T?
}

/**
 * Describes a single injection point.
 * @property multiple If true, inject all Vaxels of [type] as a list.
 * @property optional If true, return null when no candidate matches.
 * @property preferredName Parameter name used to select a Vaxel when multiple candidates match.
 */
public open class InjectionPoint<T : Any>(
    public val type: KClass<T>,
    public val qualifier: String? = null,
    public val multiple: Boolean = false,
    public val optional: Boolean = false,
    public val preferredName: String? = null,
    public val description: String = type.simpleName ?: type.toString(),
)
