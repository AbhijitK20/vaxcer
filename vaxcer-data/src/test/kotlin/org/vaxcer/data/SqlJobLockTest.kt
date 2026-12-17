package org.vaxcer.data

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.r2dbc.spi.R2dbcDataIntegrityViolationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class SqlJobLockTest {
    private val clock = Clock.fixed(Instant.ofEpochMilli(1_000_000), ZoneOffset.UTC)
    private val client = mockk<DatabaseClient>()
    private val queries = mutableMapOf<String, Query>()

    private fun query(prefix: String, rows: Long? = null, failure: Throwable? = null): Query = mockk<Query>().also { query ->
        every { query.bind(any<String>(), any()) } returns query
        if (failure != null) coEvery { query.execute() } throws failure else coEvery { query.execute() } returns rows!!
        every { client.sql(match { it.startsWith(prefix) }) } returns query
        queries[prefix] = query
    }

    @Test
    fun `when the row has expired then the update takes the lock without an insert`() = runBlocking {
        query("UPDATE", rows = 1)

        assertNotNull(SqlJobLock(client, "vaxcer_job_lock", clock).tryLock("cleanup", 60.seconds))
        verify(exactly = 0) { client.sql(match { it.startsWith("INSERT") }) }
        verify { queries.getValue("UPDATE").bind("until", 1_060_000L) }
        verify { queries.getValue("UPDATE").bind("now", 1_000_000L) }
    }

    @Test
    fun `when another instance holds the row then the insert conflict returns no lease`() = runBlocking {
        query("UPDATE", rows = 0)
        query("INSERT", failure = R2dbcDataIntegrityViolationException("duplicate key"))

        assertNull(SqlJobLock(client, "vaxcer_job_lock", clock).tryLock("cleanup", 60.seconds))
    }

    @Test
    fun `when the lease is released then the row keeps the lock only for the requested time`() = runBlocking {
        query("UPDATE", rows = 0)
        query("INSERT", rows = 1)
        val lease = assertNotNull(SqlJobLock(client, "vaxcer_job_lock", clock).tryLock("cleanup", 60.seconds))

        lease.release(5.seconds)

        verify { queries.getValue("UPDATE").bind("until", 1_005_000L) }
    }

    @Test
    fun `when the table name is not an identifier then the lock is rejected`() {
        assertFailsWith<IllegalArgumentException> { SqlJobLock(client, "locks; DROP TABLE users") }
    }

    @Test
    fun `when the lease expires while the statement waits for a connection then no lease is returned`() = runBlocking {
        var now = 1_000_000L
        val ticking = object : Clock() {
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId) = this
            override fun instant(): Instant = Instant.ofEpochMilli(now)
        }
        val update = query("UPDATE", rows = 1)
        coEvery { update.execute() } answers { now += 3_000; 1L }

        assertNull(SqlJobLock(client, "vaxcer_job_lock", ticking).tryLock("cleanup", 2.seconds))
    }
}
