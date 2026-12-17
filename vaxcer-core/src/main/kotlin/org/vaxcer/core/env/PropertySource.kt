package org.vaxcer.core.env

/** A named collection of flat properties with keys such as `a.b[0].c`. */
public class PropertySource internal constructor(
    public val name: String,
    public val properties: Map<String, String>,
    internal val literalKeys: Set<String>,
) {
    public constructor(name: String, properties: Map<String, String>) : this(name, properties, emptySet())

    override fun toString(): String = "$name (${properties.size})"
}

/** Indicates invalid configuration during startup. */
public class ConfigurationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
