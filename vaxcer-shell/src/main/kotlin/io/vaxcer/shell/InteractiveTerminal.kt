package io.vaxcer.shell

import io.vaxcer.core.ApplicationWorker
import io.vaxcer.core.container.VaxelContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import org.jline.reader.Candidate
import org.jline.reader.EndOfFileException
import org.jline.reader.LineReader
import org.jline.reader.LineReaderBuilder
import org.jline.reader.UserInterruptException
import org.jline.reader.impl.DefaultParser
import org.jline.terminal.Terminal
import org.jline.terminal.TerminalBuilder
import java.io.File

internal class ShellWorker(private val container: VaxelContainer) : ApplicationWorker {
    private var session: Job? = null

    override fun start() {
        val registry = CommandRegistry(container.vaxelDefinitions)
        val shell = ShellSession(registry, container, System.out)
        session = CoroutineScope(Dispatchers.IO).launch { shell.interact() }
    }

    override fun beginShutdown() {
        session?.cancel()
    }

    override fun stop() {
        beginShutdown()
        runBlocking { session?.join() }
    }
}

internal suspend fun ShellSession.interact() {
    // On Windows let JLine's input pump handle Ctrl+C. Native console processing can
    // hold the interrupt until the next readLine call when the command is running.
    val terminalBuilder = TerminalBuilder.builder().system(true).nativeSignals(File.separatorChar != '\\')
    terminalBuilder.build().use { terminal ->
        val reader = LineReaderBuilder.builder()
            .terminal(terminal)
            .parser(DefaultParser().eofOnUnclosedQuote(true))
            .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true)
            .completer { _, line, candidates ->
                val before = line.words().take(line.wordIndex())
                registry.completions(before).forEach { candidates.add(Candidate(it)) }
            }
            .build()

        while (true) {
            val input = try {
                runInterruptible(Dispatchers.IO) { reader.readLine("vaxcer> ") }
            } catch (_: UserInterruptException) {
                continue
            } catch (_: EndOfFileException) {
                break
            }
            if (input.isBlank()) continue
            val words = reader.parsedLine.words()
            if (words == listOf("exit")) break
            try {
                terminal.executeInterruptibly { execute(words) }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                System.err.println("Command cancelled")
            } catch (e: Exception) {
                System.err.println(e.message ?: e.javaClass.simpleName)
            }
        }
    }
}

// While reading a line, JLine handles Ctrl+C. During execution, cancel only the current child job.
private suspend fun Terminal.executeInterruptibly(block: suspend () -> Unit) = supervisorScope {
    val command = async(Dispatchers.IO, start = CoroutineStart.LAZY) { block() }
    val previous = handle(Terminal.Signal.INT) { command.cancel() }
    try {
        command.await()
    } finally {
        handle(Terminal.Signal.INT, previous)
    }
}
