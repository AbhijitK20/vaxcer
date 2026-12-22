package org.vaxcer.data

import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifySequence
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.IsolationLevel
import io.r2dbc.spi.Result
import io.r2dbc.spi.RowMetadata
import io.r2dbc.spi.Statement
import io.r2dbc.spi.TransactionDefinition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.reactive.asPublisher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import reactor.core.publisher.Mono
import reactor.core.publisher.MonoSink
import java.sql.SQLException
import java.util.function.BiFunction
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

class DatabaseClientTest {
    private val connection = mockk<Connection>()
    private val factory = mockk<ConnectionFactory>()
    private val database = mockk<Database> {
        every { connectionFactory } returns factory
        every { dialect } returns Dialect.POSTGRESQL
        every { commitTimeout } returns null
    }
    private val client = DatabaseClient(database)

    @Nested
    @DisplayName("When the client borrows a connection")
    inner class PooledConnection {
        private val closeFailure = SQLException("Close failed", "08003")

        init {
            every { factory.create() } returns flowOf(connection).asPublisher()
            every { connection.close() } returns flow<Void> { throw closeFailure }.asPublisher()
        }

        @Test
        fun `it reports a close failure after the block succeeds`() = runBlocking {
            val thrown = assertFailsWith<SQLException> {
                client.withConnection { assertSame(connection, it) }
            }

            assertSame(closeFailure, thrown)
            verify(exactly = 1) { connection.close() }
        }

        @Test
        fun `it preserves the block failure and suppresses a close failure`() = runBlocking {
            val blockFailure = IllegalStateException("Work failed")

            val thrown = assertFailsWith<IllegalStateException> {
                client.withConnection { throw blockFailure }
            }

            assertSame(blockFailure, thrown)
            assertEquals(listOf(closeFailure), thrown.suppressed.toList())
            verify(exactly = 1) { connection.close() }
        }
    }

    @Nested
    @DisplayName("When the client opens the transaction")
    inner class ClientOwned {
        private val completed = emptyFlow<Void>().asPublisher()

        init {
            every { factory.create() } returns flowOf(connection).asPublisher()
            every { connection.beginTransaction(any<TransactionDefinition>()) } returns completed
            every { connection.commitTransaction() } returns completed
            every { connection.rollbackTransaction() } returns completed
            every { connection.close() } returns completed
        }

        @Test
        fun `it names an Oracle isolation level because the driver rejects an empty definition`() = runBlocking {
            val definitions = mutableListOf<TransactionDefinition>()
            every { connection.transactionIsolationLevel } returns IsolationLevel.READ_COMMITTED
            every { connection.beginTransaction(capture(definitions)) } returns completed
            client.transactional { }
            every { database.dialect } returns Dialect.ORACLE
            client.transactional { }
            client.transactional(readOnly = true) { }
            client.transactional(IsolationLevel.SERIALIZABLE, readOnly = true) { }

            val expected = listOf(null, IsolationLevel.READ_COMMITTED, null, null)
            assertEquals(expected, definitions.map { it.getAttribute(TransactionDefinition.ISOLATION_LEVEL) })
            assertEquals(listOf(null, null, true, true), definitions.map { it.getAttribute(TransactionDefinition.READ_ONLY) })
        }

        @Test
        fun `it sets the H2 session isolation level and restores it after commit and rollback`() = runBlocking {
            val events = mutableListOf<String>()
            val definitions = mutableListOf<TransactionDefinition>()
            val result = mockk<Result> {
                every { rowsUpdated } returns flowOf(0L).asPublisher()
                every { map(any<BiFunction<io.r2dbc.spi.Row, RowMetadata, String>>()) } returns flowOf("READ COMMITTED").asPublisher()
            }
            val statement = mockk<Statement> { every { execute() } returns flowOf(result).asPublisher() }
            every { database.dialect } returns Dialect.H2
            every { connection.createStatement(any()) } answers {
                events += firstArg<String>().substringAfter("ISOLATION LEVEL ")
                statement
            }
            every { connection.beginTransaction(capture(definitions)) } answers { events += "begin"; completed }
            every { connection.commitTransaction() } answers { events += "commit"; completed }
            every { connection.rollbackTransaction() } answers { events += "rollback"; completed }

            client.transactional(IsolationLevel.SERIALIZABLE) { }
            assertFailsWith<IllegalStateException> { client.transactional(IsolationLevel.SERIALIZABLE) { error("Work failed") } }
            client.transactional(IsolationLevel.READ_COMMITTED) { }

            assertEquals(
                listOf("SERIALIZABLE", "begin", "commit", "READ COMMITTED", "SERIALIZABLE", "begin", "rollback", "READ COMMITTED", "begin", "commit"),
                events.filterNot { it.startsWith("SELECT ") },
            )
            assertTrue(definitions.all { it.getAttribute(TransactionDefinition.ISOLATION_LEVEL) == null })
        }

        @Test
        fun `it commits and closes only once after nested work succeeds`() = runBlocking {
            val result = client.transactional {
                client.transactional {
                    client.withConnection {
                        assertSame(connection, it)
                        "saved"
                    }
                }
            }

            assertEquals("saved", result)
            assertNull(client.currentTransactionConnection())
            verifySequence {
                factory.create()
                connection.beginTransaction(any<TransactionDefinition>())
                connection.commitTransaction()
                connection.close()
            }
        }

        @Test
        fun `it rolls back before closing when the block fails`() = runBlocking {
            val failure = IllegalStateException("Write failed")

            val thrown = assertFailsWith<IllegalStateException> { client.transactional { throw failure } }

            assertEquals(failure.message, thrown.message)
            verifySequence {
                connection.beginTransaction(any<TransactionDefinition>())
                connection.rollbackTransaction()
                connection.close()
            }
        }

        @Test
        fun `it rolls back and releases the connection on cancellation`() = runBlocking {
            val job = launch {
                client.transactional {
                    cancel()
                    awaitCancellation()
                }
            }

            job.join()
            assertTrue(job.isCancelled)
            verifySequence {
                connection.beginTransaction(any<TransactionDefinition>())
                connection.rollbackTransaction()
                connection.close()
            }
        }

        @Test
        fun `it completes an in-flight commit without a rollback on cancellation`() = runBlocking {
            val committing = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var committed = false
            every { connection.commitTransaction() } returns flow<Void> {
                committing.complete(Unit)
                finish.await()
                committed = true
            }.asPublisher()

            val job = launch { client.transactional { } }
            committing.await()
            job.cancel()
            finish.complete(Unit)
            job.join()

            assertTrue(committed)
            verifySequence {
                connection.beginTransaction(any<TransactionDefinition>())
                connection.commitTransaction()
                connection.close()
            }
        }

        @Test
        @Timeout(10)
        fun `it reports an unknown outcome and only discards the connection when the commit times out`() = runBlocking {
            lateinit var acknowledgment: MonoSink<Void>
            var runs = 0
            val result = mockk<Result> {
                every { rowsUpdated } returns flowOf(0L).asPublisher()
                every { map(any<BiFunction<io.r2dbc.spi.Row, RowMetadata, String>>()) } returns flowOf("READ COMMITTED").asPublisher()
            }
            every { connection.createStatement(any()) } returns mockk { every { execute() } returns flowOf(result).asPublisher() }
            every { database.dialect } returns Dialect.H2
            every { database.commitTimeout } returns 10.milliseconds
            every { connection.commitTransaction() } returns Mono.create { acknowledgment = it }
            every { connection.close() } returns Mono.never()

            assertFailsWith<UnknownCommitOutcomeException> { client.transactional(IsolationLevel.SERIALIZABLE) { runs++ } }
            acknowledgment.success()

            assertEquals(1, runs)
            verifySequence {
                connection.createStatement(match { it.startsWith("SELECT ISOLATION_LEVEL") })
                connection.createStatement(match { it.endsWith("SERIALIZABLE") })
                connection.beginTransaction(any<TransactionDefinition>())
                connection.commitTransaction()
                connection.close()
            }
        }

        @Test
        fun `it keeps the commit result and the driver failure when the database answers before the timeout`() = runBlocking {
            every { database.commitTimeout } returns 1.minutes
            assertEquals("saved", client.transactional { "saved" })

            val commitFailure = SQLException("Commit failed", "40001")
            every { connection.commitTransaction() } returns Mono.error(commitFailure)
            assertSame(commitFailure, assertFailsWith<SQLException> { client.transactional { } })
            verify(exactly = 1) { connection.rollbackTransaction() }
        }

        @Test
        fun `it still rolls back when the block reports an unknown commit on another database`() = runBlocking {
            assertFailsWith<UnknownCommitOutcomeException> {
                client.transactional { throw UnknownCommitOutcomeException(10.milliseconds) }
            }

            verifySequence {
                connection.beginTransaction(any<TransactionDefinition>())
                connection.rollbackTransaction()
                connection.close()
            }
        }

        @Test
        fun `it reports both failures when commit and rollback fail`() = runBlocking {
            val commitFailure = SQLException("Commit failed", "40001")
            val rollbackFailure = SQLException("Rollback failed", "08003")
            every { connection.commitTransaction() } returns flow<Void> { throw commitFailure }.asPublisher()
            every { connection.rollbackTransaction() } returns flow<Void> { throw rollbackFailure }.asPublisher()

            val thrown = assertFailsWith<SQLException> { client.transactional { Unit } }

            assertSame(commitFailure, thrown)
            assertEquals(listOf(rollbackFailure), thrown.suppressed.toList())
            verifySequence {
                connection.beginTransaction(any<TransactionDefinition>())
                connection.commitTransaction()
                connection.rollbackTransaction()
                connection.close()
            }
        }

        @Nested
        @DisplayName("When the caller keeps the connection")
        inner class BorrowedConnection {
            @Test
            fun `it runs successive transactions on the same session and restores auto-commit`() = runBlocking {
                every { connection.isAutoCommit } returnsMany listOf(true, false, true, false)
                every { connection.setAutoCommit(true) } returns completed

                repeat(2) {
                    val result = client.transactional(connection) {
                        client.transactional(connection) {
                            client.withConnection { session ->
                                assertSame(connection, session)
                                "saved"
                            }
                        }
                    }
                    assertEquals("saved", result)
                    assertNull(client.currentTransactionConnection())
                }

                verify { factory wasNot Called }
                verifySequence {
                    repeat(2) {
                        connection.isAutoCommit
                        connection.beginTransaction(any<TransactionDefinition>())
                        connection.commitTransaction()
                        connection.isAutoCommit
                        connection.setAutoCommit(true)
                    }
                }
            }

            @Test
            fun `it rolls back on cancellation and keeps the connection open`() = runBlocking {
                every { connection.isAutoCommit } returns true
                val job = launch {
                    client.transactional(connection) {
                        cancel()
                        awaitCancellation()
                    }
                }
                job.join()

                assertTrue(job.isCancelled)
                verifySequence {
                    connection.isAutoCommit
                    connection.beginTransaction(any<TransactionDefinition>())
                    connection.rollbackTransaction()
                    connection.isAutoCommit
                }
            }

            @Test
            fun `it completes an in-flight commit before returning the connection on cancellation`() = runBlocking {
                every { connection.isAutoCommit } returns true
                val committing = CompletableDeferred<Unit>()
                val finish = CompletableDeferred<Unit>()
                var committed = false
                every { connection.commitTransaction() } returns flow<Void> {
                    committing.complete(Unit)
                    finish.await()
                    committed = true
                }.asPublisher()

                val job = launch { client.transactional(connection) {} }
                committing.await()
                job.cancel()
                finish.complete(Unit)
                job.join()

                assertTrue(committed)
                verifySequence {
                    connection.isAutoCommit
                    connection.beginTransaction(any<TransactionDefinition>())
                    connection.commitTransaction()
                    connection.isAutoCommit
                }
            }

            @Test
            @Timeout(10)
            fun `it leaves the connection untouched after a commit timeout`() = runBlocking {
                every { connection.isAutoCommit } returns true
                every { database.commitTimeout } returns 10.milliseconds
                every { connection.commitTransaction() } returns Mono.never()

                assertFailsWith<UnknownCommitOutcomeException> { client.transactional(connection) { } }

                verifySequence {
                    connection.isAutoCommit
                    connection.beginTransaction(any<TransactionDefinition>())
                    connection.commitTransaction()
                }
            }

            @Test
            fun `it leaves an unbound connection in manual commit mode to its owner`() = runBlocking {
                every { connection.isAutoCommit } returns false

                assertFailsWith<IllegalStateException> {
                    client.transactional(connection) { fail("Unexpected transaction on a busy connection") }
                }
                verifySequence { connection.isAutoCommit }
            }
        }
    }

    @Nested
    @DisplayName("When the caller supplies an active connection")
    inner class CallerOwned {
        @Test
        fun `it reuses the connection and leaves commit and close to the caller`() = runBlocking {
            client.withTransactionConnection(connection) {
                client.transactional(connection) {
                    client.transactional { assertSame(connection, client.currentTransactionConnection()) }
                }
            }

            assertNull(client.currentTransactionConnection())
            verify { listOf(factory, connection) wasNot Called }
        }

        @Test
        fun `it rejects a different connection and preserves the original binding`() = runBlocking {
            val other = mockk<Connection>()
            client.withTransactionConnection(connection) {
                assertFailsWith<IllegalStateException> {
                    client.withTransactionConnection(other) { fail("Unexpected transaction replacement") }
                }
                assertFailsWith<IllegalStateException> {
                    client.transactional(other) { fail("Unexpected transaction on a second connection") }
                }
                assertSame(connection, client.currentTransactionConnection())
            }
            verify { other wasNot Called }
        }
    }
}
