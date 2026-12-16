package io.vaxcer.data.mongodb

import com.mongodb.TransactionOptions
import com.mongodb.kotlin.client.coroutine.ClientSession
import com.mongodb.kotlin.client.coroutine.MongoClient
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Runs [block] once in a new transaction and returns its result after commit.
 * Pass the supplied session to every MongoDB operation in the block and run those operations sequentially.
 * The session belongs to this call. The helper aborts an active transaction when the block fails or is cancelled.
 * Once commit starts, it runs to completion before the session closes. Commit errors propagate to the caller.
 */
public suspend fun <T> MongoClient.transactional(
    options: TransactionOptions? = null,
    block: suspend (ClientSession) -> T,
): T {
    currentCoroutineContext().ensureActive()
    return startSession().use { session ->
        currentCoroutineContext().ensureActive()
        if (options == null) session.startTransaction() else session.startTransaction(options)
        val result = try {
            block(session).also { currentCoroutineContext().ensureActive() }
        } catch (failure: Throwable) {
            try {
                withContext(NonCancellable) {
                    if (session.hasActiveTransaction()) session.abortTransaction()
                }
            } catch (cleanup: Throwable) {
                if (cleanup !== failure) failure.addSuppressed(cleanup)
            }
            throw failure
        }
        withContext(NonCancellable) { session.commitTransaction() }
        currentCoroutineContext().ensureActive()
        result
    }
}
