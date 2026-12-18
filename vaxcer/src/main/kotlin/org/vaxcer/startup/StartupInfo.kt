package org.vaxcer.startup

/** A snapshot taken after the listener and workers have started. It contains no configuration values. */
public class StartupInfo internal constructor(
    public val applicationName: String,
    public val profiles: List<String>,
    public val configurationFiles: List<String>,
    /** Extension modules discovered on the classpath. */
    public val modules: List<String>,
    public val vaxelCount: Int,
    public val routeCount: Int,
    /** Actual HTTP port, or null in worker mode. */
    public val port: Int?,
    public val elapsedMillis: Long,
)
