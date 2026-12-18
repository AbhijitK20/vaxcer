package org.vaxcer.startup

import org.vaxcer.web.routing.VaxcerDsl

/** Controls the framework's startup INFO messages for a single application. */
@VaxcerDsl
public class StartupLog internal constructor() {
    /** Overrides `vaxcer.startup.enabled` when set. */
    public var enabled: Boolean? = null

    internal val excluded = mutableSetOf<String>()
    internal val entries = linkedMapOf<String, (StartupInfo) -> String?>()

    /** Omit an entry, including a module entry registered later. */
    public fun remove(id: String) {
        require(id.isNotBlank()) { "A startup entry needs a nonblank ID" }
        excluded += id
    }

    /** Add or replace a line. Evaluate it at readiness, unless excluded. Return null to omit it. */
    public fun entry(id: String, message: (StartupInfo) -> String?) {
        require(id.isNotBlank()) { "A startup entry needs a nonblank ID" }
        entries[id] = message
    }
}
