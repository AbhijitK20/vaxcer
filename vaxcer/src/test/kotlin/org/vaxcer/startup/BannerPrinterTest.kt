package org.vaxcer.startup

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory
import org.vaxcer.core.env.Environment
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BannerPrinterTest {
    @Test
    fun `the built-in banner uses the packaged framework version`() {
        val printer = BannerPrinter(Environment.empty(), null, null, resources())
        val text = assertNotNull(printer.render("Orders"))
        assertContains(text, ":: Vaxcer ::")
        assertContains(text, Regex("""\(v\d+\.\d+[^)]*\)"""))
    }

    @Test
    fun `the default resource preserves indentation and expands only banner variables`() {
        val environment = Environment.of("database.password" to "private")
        val file = "  Orders ✦ \n  \${application.name} / \${java.version} / \${vaxcer.version}\n\${database.password}\n"
        val printer = BannerPrinter(environment, null, null, resources("banner.txt" to file))
        val text = assertNotNull(printer.render("Orders"))
        assertContains(text, "  Orders ✦ \n  Orders / ${System.getProperty("java.version")} / ")
        assertContains(text, "\${database.password}")
        assertFalse(text.contains("private"))
        assertFalse(text.contains("\${vaxcer.version}"))
    }

    @Test
    fun `a configured resource takes precedence over banner txt`() {
        val environment = Environment.of("vaxcer.banner.location" to "classpath:/branding/service.txt")
        val files = resources("banner.txt" to "Default", "branding/service.txt" to "Service")
        assertEquals("Service", BannerPrinter(environment, null, null, files).render("Orders"))
    }

    @Test
    fun `a missing or invalid explicit location fails with a configuration hint`() {
        for (path in listOf("classpath:missing.txt", "classpath:/", "https://example.com/logo")) {
            val environment = Environment.of("vaxcer.banner.location" to path)
            val error = assertFailsWith<IllegalArgumentException> {
                BannerPrinter(environment, null, null, resources()).render("Orders")
            }
            assertContains(error.message.orEmpty().lowercase(), "banner")
        }
    }

    @Test
    fun `off skips the renderer and location lookup`() {
        val environment = Environment.of("vaxcer.banner.mode" to "off", "vaxcer.banner.location" to "\${unresolved}")
        assertNull(BannerPrinter(environment, null, null).render("Orders"))
        assertNull(BannerPrinter(environment, null, Banner { error("Banner is off") }).render("Orders"))
    }

    @Test
    fun `the builder can override both mode and location`() {
        val environment = Environment.of("vaxcer.banner.mode" to "off", "vaxcer.banner.location" to "classpath:missing")
        val printer = BannerPrinter(environment, BannerMode.LOG, Banner { "Welcome to $it" }, resources())
        assertEquals("Welcome to Orders", printer.render("Orders"))
    }

    @Test
    fun `each mode writes the banner only to its own output`() {
        assertEquals("Hello Orders" + System.lineSeparator() to emptyList(), printed(BannerMode.CONSOLE))
        assertEquals("" to listOf(Level.INFO to "\nHello Orders"), printed(BannerMode.LOG))
        assertEquals("" to emptyList(), printed(BannerMode.OFF))
    }

    @Test
    fun `a failing renderer logs a warning and prints no banner`() {
        val failing = Banner { error("Cannot read the build information") }
        assertEquals("" to listOf(Level.WARN to "Cannot render the startup banner"), printed(BannerMode.CONSOLE, failing))
    }

    /** Returns the standard output and the log events of one [BannerPrinter.print] call. */
    private fun printed(mode: BannerMode, banner: Banner = Banner { "Hello $it" }): Pair<String, List<Pair<Level, String>>> {
        val logger = LoggerFactory.getLogger(BannerPrinter::class.java) as Logger
        val events = ListAppender<ILoggingEvent>().apply { start() }
        val output = ByteArrayOutputStream()
        val (stdout, level, additive) = Triple(System.out, logger.level, logger.isAdditive)
        logger.addAppender(events)
        logger.level = Level.INFO
        // Keep the event away from the console appender, which also writes to standard output.
        logger.isAdditive = false
        System.setOut(PrintStream(output, true))
        try {
            BannerPrinter(Environment.empty(), mode, banner).print("Orders")
        } finally {
            System.setOut(stdout)
            logger.isAdditive = additive
            logger.level = level
            logger.detachAppender(events)
        }
        return output.toString() to events.list.map { it.level to it.formattedMessage }
    }

    private fun resources(vararg files: Pair<String, String>): ClassLoader = object : ClassLoader(null) {
        override fun getResourceAsStream(name: String): InputStream? = files.toMap()[name]?.byteInputStream()
    }
}
