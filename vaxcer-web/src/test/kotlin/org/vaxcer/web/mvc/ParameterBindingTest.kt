package org.vaxcer.web.mvc

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.core.pagination.PageRequest
import org.vaxcer.runtime.RequestContext
import org.vaxcer.web.annotation.CookieValue
import org.vaxcer.web.annotation.FormField
import org.vaxcer.web.annotation.Pagination
import org.vaxcer.web.annotation.PathVariable
import org.vaxcer.web.annotation.RequestParam
import org.vaxcer.web.error.BindingException
import org.vaxcer.web.http.FilePart
import org.vaxcer.web.http.Form
import org.vaxcer.web.http.HttpRequest
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.reflect.KFunction
import kotlin.reflect.full.valueParameters
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class ParameterBindingTest {
    private val resolver = BuiltinArgumentResolver(mockk())

    @Suppress("UNUSED_PARAMETER")
    private fun cookies(@CookieValue session: String, @CookieValue("theme") color: String = "light") {}

    @Suppress("UNUSED_PARAMETER")
    private fun fields(@FormField count: Int, @FormField file: FilePart?, @FormField tags: List<String>) {}

    private enum class Format { PLAIN_TEXT, JSON }

    @Suppress("UNUSED_PARAMETER")
    private fun strict(
        @PathVariable(strict = true) id: Long,
        @RequestParam(strict = true) formats: Set<Format>,
        @RequestParam(strict = true) count: Byte? = 1,
        @RequestParam format: Format,
        @RequestParam(strict = true) optionalFormat: Format?,
        @RequestParam optionalCount: Byte? = 1,
    ) {}

    @Suppress("UNUSED_PARAMETER")
    private fun unsupported(@RequestParam(strict = true) flag: Boolean) {}

    @Suppress("UNUSED_PARAMETER")
    private fun pages(
        request: PageRequest,
        @Pagination(defaultSize = 5, maxSize = 12) custom: PageRequest,
        optional: PageRequest = PageRequest(size = 50),
    ) {}

    private fun binder(function: KFunction<*>, name: String): ArgumentBinder {
        val parameter = function.valueParameters.single { it.name == name }
        return requireNotNull(resolver.binderFor(MethodParameter(parameter, function.name)))
    }

    @Test
    fun `page requests select the Kotlin default only when both query parameters are absent`() = runTest {
        val request = mockk<HttpRequest>()
        val optional = binder(::pages, "optional")
        every { request.queryParameter(any()) } returns null
        assertSame(ArgumentBinder.Missing, optional.bind(request))
        every { request.queryParameter("page") } returns "2"
        assertEquals(PageRequest(2, 20), optional.bind(request))
        every { request.queryParameter("page") } returns null
        every { request.queryParameter("size") } returns "8"
        assertEquals(PageRequest(0, 8), optional.bind(request))
        every { request.queryParameter("size") } returns ""
        assertFailsWith<BindingException> { optional.bind(request) }
    }

    @Test
    fun `page requests apply default bounds and reject invalid offsets`() = runTest {
        val request = mockk<HttpRequest>()
        every { request.queryParameter(any()) } returns null
        assertEquals(PageRequest(), binder(::pages, "request").bind(request))
        val custom = binder(::pages, "custom")
        assertEquals(PageRequest(0, 5), custom.bind(request))
        every { request.queryParameter("page") } returns "2"
        every { request.queryParameter("size") } returns "12"
        assertEquals(PageRequest(2, 12), custom.bind(request))
        for ((page, size) in listOf("-1" to "1", "1" to "0", "0" to "13", "1" to "", Long.MAX_VALUE.toString() to "2")) {
            every { request.queryParameter("page") } returns page
            every { request.queryParameter("size") } returns size
            assertFailsWith<BindingException> { custom.bind(request) }
        }
    }

    @Test
    fun `strict integers accept signed decimal digits within the declared range`() = runTest {
        val id = binder(::strict, "id")
        val request = mockk<HttpRequest>()
        for ((text, value) in mapOf("57" to 57L, "+0057" to 57L, "-1" to -1L)) {
            every { request.pathVariables } returns mapOf("id" to text)
            assertEquals(value, id.bind(request))
        }
        for (text in listOf(" 57", "57 ", "５７", "5.7", "0x39", "9223372036854775808")) {
            every { request.pathVariables } returns mapOf("id" to text)
            assertFailsWith<BindingException> { id.bind(request) }
        }
        val count = binder(::strict, "count")
        every { request.queryParameter("count") } returns "128"
        assertFailsWith<BindingException> { count.bind(request) }
        every { request.queryParameter("count") } returns null
        assertSame(ArgumentBinder.Missing, count.bind(request))
    }

    @Test
    fun `strict scalars reject empty input and keep Kotlin defaults for absent parameters`() = runTest {
        val request = mockk<HttpRequest>()
        val count = binder(::strict, "count")
        val format = binder(::strict, "optionalFormat")
        val optionalCount = binder(::strict, "optionalCount")
        every { request.queryParameter(any()) } returns ""
        assertFailsWith<BindingException> { count.bind(request) }
        assertFailsWith<BindingException> { format.bind(request) }
        assertSame(ArgumentBinder.Missing, optionalCount.bind(request))

        every { request.queryParameter(any()) } returns null
        assertSame(ArgumentBinder.Missing, count.bind(request))
        assertNull(format.bind(request))
    }

    @Test
    fun `strict enum collections check the spelling of every supplied value`() = runTest {
        val formats = binder(::strict, "formats")
        val request = mockk<HttpRequest>()
        every { request.queryParameters } returns mapOf("formats" to listOf("PLAIN_TEXT", "JSON", "JSON"))
        assertEquals(setOf(Format.PLAIN_TEXT, Format.JSON), formats.bind(request))
        for (text in listOf("json", " PLAIN_TEXT", "PLAIN-TEXT", "PLAINTEXT", "")) {
            every { request.queryParameters } returns mapOf("formats" to listOf("JSON", text))
            assertFailsWith<BindingException> { formats.bind(request) }
        }
        every { request.queryParameter("format") } returns "plain-text"
        assertEquals(Format.PLAIN_TEXT, binder(::strict, "format").bind(request))
    }

    @Test
    fun `strict binding rejects unsupported parameter types during registration`() {
        assertFailsWith<IllegalStateException> { binder(::unsupported, "flag") }
    }

    @Test
    fun `when a cookie is absent then its declared default is requested`() = runTest {
        val request = mockk<HttpRequest> { every { cookies } returns mapOf("session" to "abc") }

        assertEquals("abc", binder(::cookies, "session").bind(request))
        assertSame(ArgumentBinder.Missing, binder(::cookies, "color").bind(request))
    }

    @Test
    fun `when a required cookie is absent then binding fails`() = runTest {
        val request = mockk<HttpRequest> { every { cookies } returns emptyMap() }
        assertFailsWith<BindingException> { binder(::cookies, "session").bind(request) }
    }

    @Test
    fun `when form fields have several values then binding uses the parameter type`() = runTest {
        val file = FilePart("file", "photo.png", "image/png", byteArrayOf(1))
        val context = RequestContext("test")
        context[Form.ATTRIBUTE] = Form(mapOf("count" to listOf("3"), "tags" to listOf("a", "b")), mapOf("file" to listOf(file)))
        val request = mockk<HttpRequest>()
        withContext(context) {
            assertEquals(3, binder(::fields, "count").bind(request))
            assertEquals(listOf("a", "b"), binder(::fields, "tags").bind(request))
            assertSame(file, binder(::fields, "file").bind(request))
        }
    }

    @Test
    fun `when a nullable upload is absent then binding returns null`() = runTest {
        val context = RequestContext("test")
        context[Form.ATTRIBUTE] = Form.EMPTY
        withContext(context) { assertNull(binder(::fields, "file").bind(mockk())) }
    }
}
