package org.vaxcer.core.container

/** Receives startup diagnostics on the registration thread. */
public interface VaxelObserver {
    /** A scanned definition, including reflective fallback in a generated registry. */
    public fun definition(definition: VaxelDefinition, generated: Boolean)

    /** The actual name selected for an injection point during construction. */
    public fun dependency(owner: String, dependency: String)
}
