package org.vaxcer.data

import io.r2dbc.spi.R2dbcDataIntegrityViolationException
import org.vaxcer.core.JobLease
import org.vaxcer.core.JobLock
import java.time.Clock
import java.util.UUID
import kotlin.time.Duration

/**
 * Stores [JobLock] locks as rows of [table]. Create the table before the first lock, for example with Flyway:
 *
 * ```sql
 * CREATE TABLE vaxcer_job_lock (
 *     name VARCHAR(200) PRIMARY KEY,
 *     locked_until BIGINT NOT NULL,
 *     locked_by VARCHAR(36) NOT NULL
 * );
 * ```
 *
 * `locked_until` holds epoch milliseconds from the clock of the application instance, so keep instance clocks synchronized.
 * Call [tryLock] outside a transaction. A failed insert can abort the surrounding transaction on some databases.
 */
public class SqlJobLock internal constructor(
    private val client: DatabaseClient,
    private val table: String,
    private val clock: Clock,
) : JobLock {
    public constructor(client: DatabaseClient, table: String = "vaxcer_job_lock") : this(client, table, Clock.systemUTC())

    init {
        require(TABLE_NAME.matches(table)) { "Lock table must be a plain or schema-qualified SQL identifier: '$table'" }
    }

    override suspend fun tryLock(name: String, lockAtMostFor: Duration): JobLease? {
        require(name.isNotBlank() && name.length <= 200) { "Lock name must be nonblank and at most 200 characters" }
        require(lockAtMostFor.isPositive() && lockAtMostFor.isFinite()) { "lockAtMostFor must be positive and finite" }
        val owner = UUID.randomUUID().toString()
        val now = clock.millis()
        val until = now + lockAtMostFor.inWholeMilliseconds
        val taken = client.sql("UPDATE $table SET locked_until = :until, locked_by = :owner WHERE name = :name AND locked_until <= :now")
            .bind("until", until).bind("owner", owner).bind("name", name).bind("now", now)
            .execute()
        if (taken == 0L) {
            try {
                client.sql("INSERT INTO $table (name, locked_until, locked_by) VALUES (:name, :until, :owner)")
                    .bind("name", name).bind("until", until).bind("owner", owner)
                    .execute()
            } catch (_: R2dbcDataIntegrityViolationException) {
                // Another instance holds the lock, or inserted the row first.
                return null
            }
        }
        // Waiting for a pooled connection can outlast the lease. Another instance can then take the expired row.
        if (clock.millis() >= until) return null
        return JobLease { keepFor ->
            // Keep the row so that the next acquisition only needs an update.
            client.sql("UPDATE $table SET locked_until = :until WHERE name = :name AND locked_by = :owner")
                .bind("until", clock.millis() + keepFor.coerceAtLeast(Duration.ZERO).inWholeMilliseconds)
                .bind("name", name).bind("owner", owner)
                .execute()
        }
    }

    private companion object {
        val TABLE_NAME = Regex("""[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)?""")
    }
}
