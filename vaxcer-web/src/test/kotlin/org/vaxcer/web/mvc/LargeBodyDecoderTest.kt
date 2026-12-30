package org.vaxcer.web.mvc

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.jupiter.api.Test
import org.vaxcer.web.annotation.RequestBody
import org.vaxcer.web.error.BindingException
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.HttpStatus
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.json.KotlinxJsonCodec
import java.lang.reflect.Type
import kotlin.coroutines.CoroutineContext
import kotlin.reflect.full.valueParameters
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LargeBodyDecoderTest {
    /** Holds tasks until the test runs them, so each step is deterministic on the test thread. */
    private class QueuedDispatcher : CoroutineDispatcher() {
        val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    /** Written as a literal, so the tests pin the threshold instead of following the implementation. */
    private val oneMiB = 1_048_576

    private val loop = QueuedDispatcher()
    private val pool = QueuedDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + loop)
    private val decoder = LargeBodyDecoder(pool, permits = 1)
    private val outcomes = mutableListOf<Result<Any?>>()

    /** Starts a request on [loop] and runs it until it completes or waits for [pool]. */
    private fun start(block: suspend () -> Any?): Job {
        val job = scope.launch { outcomes += runCatching { block() } }
        loop.runAll()
        return job
    }

    private fun decode(size: Int = oneMiB, read: () -> Any?): Job = start { decoder.decode(size, read) }

    private fun finish() {
        pool.runAll()
        loop.runAll()
    }

    private fun assertPermitAvailable() {
        decode { "next" }
        assertEquals(1, pool.tasks.size)
        finish()
        assertEquals("next", outcomes.last().getOrThrow())
    }

    @Test
    fun `a body at the threshold uses the pool and resumes on the original dispatcher`() {
        decode(oneMiB - 1) { "small" }
        assertEquals(0, pool.tasks.size)
        assertEquals(listOf<Any?>("small"), outcomes.map { it.getOrThrow() })

        decode(oneMiB) { "large" }
        assertEquals(1, pool.tasks.size)
        pool.runAll()
        assertEquals(1, outcomes.size)
        assertEquals(1, loop.tasks.size)
        loop.runAll()
        assertEquals(listOf<Any?>("small", "large"), outcomes.map { it.getOrThrow() })
    }

    @Test
    fun `when no permit is free then the caller decodes the body inline`() {
        decode { "pooled" }
        decode { "inline" }
        assertEquals(1, pool.tasks.size)
        assertEquals(listOf<Any?>("inline"), outcomes.map { it.getOrThrow() })

        finish()
        assertEquals("pooled", outcomes.last().getOrThrow())
        assertPermitAvailable()
    }

    @Test
    fun `a decoding failure reaches the caller and returns the permit`() {
        decode { throw BindingException("Invalid JSON body") }
        finish()
        assertEquals("Invalid JSON body", assertIs<BindingException>(outcomes.single().exceptionOrNull()).reason)
        assertPermitAvailable()
    }

    @Test
    fun `cancellation before decoding keeps the permit until the queued task ends`() {
        var reads = 0
        decode { reads++ }.cancel()
        decode { "inline" }
        assertEquals(listOf<Any?>("inline"), outcomes.map { it.getOrThrow() })

        finish()
        assertEquals(0, reads)
        assertIs<CancellationException>(outcomes.last().exceptionOrNull())
        assertPermitAvailable()
    }

    @Test
    fun `cancellation during decoding discards the value and returns the permit`() {
        lateinit var job: Job
        job = decode {
            job.cancel()
            "discarded"
        }
        finish()
        assertIs<CancellationException>(outcomes.single().exceptionOrNull())
        assertPermitAvailable()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun names(@RequestBody body: List<String>) {}

    private fun bind(codec: JsonCodec, json: String, contentType: String = JsonCodec.CONTENT_TYPE): Job {
        val handler = ::names
        val parameter = MethodParameter(handler.valueParameters.single(), handler.name)
        val binder = requireNotNull(BuiltinArgumentResolver(codec, largeBodies = decoder).binderFor(parameter))
        val request = mockk<HttpRequest> {
            every { headers } returns HttpHeaders.of(HttpHeaders.CONTENT_TYPE to contentType)
            every { body } returns json.encodeToByteArray()
        }
        return start { binder.bind(request) }
    }

    @Test
    fun `only the built-in codec uses the pool and only after the content type is accepted`() {
        // Two UTF-8 bytes per character plus four ASCII bytes of JSON syntax: exactly 1 MiB, but fewer characters.
        val name = "\u00e9".repeat((oneMiB - 4) / 2)
        val json = """["$name"]"""
        val custom = object : JsonCodec {
            override fun read(bytes: ByteArray, type: Type): Any = listOf("custom")
            override fun write(value: Any?): ByteArray = error("unused")
        }

        bind(custom, json)
        assertEquals(listOf("custom"), outcomes.last().getOrThrow())
        bind(KotlinxJsonCodec(), json, contentType = "text/plain")
        assertEquals(HttpStatus.UNSUPPORTED_MEDIA_TYPE, assertIs<ResponseStatusException>(outcomes.last().exceptionOrNull()).status)
        assertEquals(0, pool.tasks.size)

        bind(KotlinxJsonCodec(), json)
        assertEquals(1, pool.tasks.size)
        finish()
        assertEquals(listOf(name), outcomes.last().getOrThrow())
    }
}
