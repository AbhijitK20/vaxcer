package org.vaxcer.shell

import org.vaxcer.core.container.VaxelDefinition
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class CommandRegistryTest {
    @ShellComponent
    private class Commands {
        @Command("jobs")
        fun all() = "all"

        @Command("jobs run", description = "Run a scheduled job")
        suspend fun run(
            @Argument name: String,
            @Option("wait") timeout: Duration = 5.seconds,
            @Option dry: Boolean = false,
            @Option tag: String?,
        ) = listOf(name, timeout.toString(), dry.toString(), tag)
    }

    private val definition = VaxelDefinition("commands", Commands::class) { error("Unexpected component creation") }
    private val registry = CommandRegistry(listOf(definition))

    @Test
    fun `help and completion use the declarations without creating components`() {
        val help = registry.help(listOf("jobs", "run", "--help"))!!
        assertContains(help, "jobs run <name> [--wait <value>] [--dry] [--tag <value>]")
        assertContains(help, "Run a scheduled job")
        assertEquals(help, registry.help(listOf("help", "jobs", "run")))
        assertEquals(help, registry.help(listOf("jobs", "run", "cleanup", "--help")))
        assertContains(registry.completions(listOf("jobs")), "run")
        assertContains(registry.completions(listOf("jobs", "run", "cleanup")), "--wait")
    }

    @Test
    fun `the longest matching path wins and omitted options keep Kotlin defaults`() = runTest {
        val commands = Commands()
        assertEquals("all", registry.bind(listOf("jobs")).invoke(commands))
        val command = registry.bind(listOf("jobs", "run", "remove expired", "--format=json"))
        assertEquals(OutputFormat.JSON, command.format)
        assertEquals(listOf("remove expired", "5s", "false", null), command.invoke(commands))
    }

    @Test
    fun `named options use the shared converters and double dash ends option parsing`() = runTest {
        val words = listOf("jobs", "run", "--wait", "30s", "--tag=a=b", "--dry", "--", "--help")
        assertEquals(null, registry.help(words))
        assertEquals(listOf("--help", "30s", "true", "a=b"), registry.bind(words).invoke(Commands()))
    }

    @Test
    fun `a flag before a positional value preserves the argument`() = runTest {
        val command = registry.bind(listOf("jobs", "run", "--dry", "cleanup"))
        assertEquals(listOf("cleanup", "5s", "true", null), command.invoke(Commands()))
    }

    @Test
    fun `duplicate command paths are rejected at registration`() {
        val error = assertFailsWith<IllegalArgumentException> { CommandRegistry(listOf(definition, definition)) }
        assertContains(error.message!!, "Duplicate command")
    }

    @Test
    fun `invalid input identifies the option or argument before invocation`() {
        val cases = mapOf(
            listOf("jobs", "missing") to "Too many arguments",
            listOf("jobs", "run") to "Missing name",
            listOf("jobs", "run", "x", "--oops") to "Unknown option",
            listOf("jobs", "run", "x", "--tag") to "Missing value",
            listOf("jobs", "run", "x", "--wait", "never") to "Invalid value for --wait",
            listOf("jobs", "run", "x", "--dry", "--dry") to "Duplicate option",
            listOf("jobs", "run", "x", "--format=xml") to "Expected --format",
        )
        for ((tokens, reason) in cases) {
            val error = assertFailsWith<UsageError> { registry.bind(tokens) }
            assertContains(error.message!!, reason)
        }
    }
}
