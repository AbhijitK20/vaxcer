package io.vaxcer

import io.vaxcer.core.ApplicationWorker
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory

internal abstract class ScheduledWorker(
    name: String,
    dispatcher: CoroutineDispatcher,
    failureMessage: String,
    task: suspend () -> Unit,
) : ApplicationWorker {
    init {
        require(name.isNotBlank()) { "Worker name must not be blank" }
    }

    private val job = CoroutineScope(dispatcher + CoroutineName(name)).launch(start = CoroutineStart.LAZY) {
        runSchedule {
            ensureActive()
            try {
                coroutineScope { task() }
            } catch (e: Exception) {
                ensureActive()
                LoggerFactory.getLogger(this@ScheduledWorker.javaClass).error(failureMessage, name, e)
            }
        }
    }

    protected abstract suspend fun runSchedule(runTask: suspend () -> Unit)

    override fun start() {
        job.start()
    }

    override fun beginShutdown() {
        job.cancel()
    }

    override fun stop() {
        runBlocking { job.cancelAndJoin() }
    }
}
