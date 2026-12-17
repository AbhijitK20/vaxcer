package org.vaxcer.core

/** Starts after the server binds, or after container initialization in worker mode. [stop] returns after in-flight work has been cleaned up. */
public interface ApplicationWorker {
    public fun start()
    /** Requests that the worker stop accepting new work and returns immediately. */
    public fun beginShutdown() {}
    public fun stop()
}
