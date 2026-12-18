package org.vaxcer.startup

/** Register a Vaxel of this type to report a module's status when the application is ready. */
public interface StartupLogContributor {
    /** Stable entry name for `vaxcer.startup.exclude` and [StartupLog.remove]. */
    public val id: String

    /** Return null to omit this line. Do not include credentials or other secrets. */
    public fun message(info: StartupInfo): String?
}
