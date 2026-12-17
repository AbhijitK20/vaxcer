package org.vaxcer.core

/** Observes the application's managed connection pool without depending on a driver or metrics library. */
public interface ConnectionPoolObserver {
    /** Live counts. Reading these properties must not borrow a connection. */
    public interface Pool {
        public val acquired: Int
        public val idle: Int
        public val maxSize: Int
        public val pending: Int
    }

    public enum class Outcome { SUCCESS, TIMEOUT, CANCELLED, ERROR }

    public fun observe(pool: Pool)

    /** Called once per acquisition attempt, before the caller starts using the connection. */
    public fun acquisition(outcome: Outcome, elapsedNanos: Long)
}
