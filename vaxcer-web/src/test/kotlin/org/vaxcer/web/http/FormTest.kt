package org.vaxcer.web.http

import org.vaxcer.runtime.RequestContext
import org.vaxcer.web.error.ResponseStatusException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class FormTest {
    @Test
    fun `when fields are URL encoded then parsing decodes UTF-8 and preserves repeated values`() = runBlocking {
        val form = Form.parse("application/x-www-form-urlencoded; charset=UTF-8", "name=%ED%95%9C+%EA%B8%80&tag=a&tag=b&empty&=x".toByteArray())
        assertEquals("한 글", form.field("name"))
        assertEquals(listOf("a", "b"), form.fields["tag"])
        assertEquals("", form.field("empty"))
        assertEquals("x", form.field(""))
    }

    @Test
    fun `when a multipart body mixes fields and files then parsing preserves metadata and contents`() = runBlocking {
        val body = "preamble\r\n--b0\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\n안녕\r\n" +
            "--b0\r\nContent-Disposition: form-data; name=\"doc\"; filename=\"a.txt\"; filename*=UTF-8''%ED%8C%8C%EC%9D%BC.txt\r\n" +
            "Content-Type: text/plain\r\n\r\nline1\r\n--b0-not-a-delimiter\r\n--b0\r\n" +
            "Content-Disposition: form-data; name=\"raw\"; filename=\"r.bin\"\r\n\r\n\u0000\u0001\r\n--b0--\r\nepilogue"
        val form = Form.parse("multipart/form-data; boundary=\"b0\"", body.toByteArray())
        assertEquals("안녕", form.field("title"))
        val doc = form.file("doc")!!
        assertEquals("파일.txt", doc.filename)
        assertEquals("text/plain", doc.contentType)
        assertEquals("line1\r\n--b0-not-a-delimiter", String(doc.bytes()))
        assertEquals("application/octet-stream", form.file("raw")!!.contentType)
        assertEquals(2, form.file("raw")!!.size)
        assertNull(form.file("title"))
    }

    @Test
    fun `when a multipart body starts at its delimiter then the first field is read`() = runBlocking {
        val body = "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1\r\n--x--"
        assertEquals("1", Form.parse("multipart/form-data; boundary=x", body.toByteArray()).field("a"))
    }

    @Test
    fun `when a boundary spans byte chunks then multipart parsing still finds each part`() = runBlocking {
        val form = Form.parse(MULTIPART, stream(SAMPLE.toByteArray(), chunk = 1), MultipartConfig(), spool = false)
        assertEquals("v", form.field("k"))
        assertEquals("a\r\n--bx-b", String(form.file("f")!!.bytes()))
        assertEquals(listOf("k", "f").toSet(), form.fields.keys + form.files.keys)
    }

    @Test
    fun `when a body exceeds its file or request limit then parsing fails with 413`() = runBlocking {
        val body = multipart("big", ByteArray(5000))
        val tooBigFile = assertFailsWith<ResponseStatusException> {
            Form.parse(MULTIPART, stream(body, chunk = 512), MultipartConfig(maxFileSize = 4000), spool = false)
        }
        assertEquals(413, tooBigFile.status.code)
        val tooBigRequest = assertFailsWith<ResponseStatusException> {
            Form.parse(MULTIPART, stream(body, chunk = 512), MultipartConfig(maxRequestSize = 3000), spool = false)
        }
        assertEquals(413, tooBigRequest.status.code)
        val declared = assertFailsWith<ResponseStatusException> {
            Form.parse(MULTIPART, stream(body, length = body.size.toLong()), MultipartConfig(maxRequestSize = 3000), spool = false)
        }
        assertEquals(413, declared.status.code)
    }

    @Test
    fun `when form input is malformed or unsupported then parsing reports the corresponding HTTP status`() = runBlocking {
        assertEquals(400, assertFailsWith<ResponseStatusException> { Form.parse("multipart/form-data", ByteArray(0)) }.status.code)
        val unterminated = "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1"
        assertEquals(400, assertFailsWith<ResponseStatusException> { Form.parse("multipart/form-data; boundary=x", unterminated.toByteArray()) }.status.code)
        assertEquals(415, assertFailsWith<ResponseStatusException> { Form.parse("application/json", "{}".toByteArray()) }.status.code)
    }

    @Test
    fun `when the number of form fields exceeds the limit then parsing fails with 413`() = runBlocking {
        val body = (0..Form.MAX_FIELDS).joinToString("&") { "f$it=1" }
        assertEquals(413, assertFailsWith<ResponseStatusException> { Form.parse("application/x-www-form-urlencoded", body.toByteArray()) }.status.code)
    }

    @Test
    fun `when the same request context reads a form twice then it reuses the parsed form`() = runBlocking {
        val request = object : HttpRequest {
            override val method = HttpMethod.POST
            override val path = "/"
            override val headers = HttpHeaders.of(HttpHeaders.CONTENT_TYPE to "application/x-www-form-urlencoded")
            override val queryParameters = emptyMap<String, List<String>>()
            override val pathVariables = emptyMap<String, String>()
            override val body = "a=1".toByteArray()
        }
        withContext(RequestContext("r1")) { assertSame(request.form(), request.form()) }
        assertEquals("1", request.form().field("a"))
    }

    @Test
    fun `when a quoted parameter contains a semicolon or an escaped quote then it is read whole`() {
        val disposition = "form-data; name=\"doc\"; filename=\"report;v2 \\\"final\\\".pdf\"; size=3"
        assertEquals("doc", MediaTypes.parameter(disposition, "name"))
        assertEquals("report;v2 \"final\".pdf", MediaTypes.parameter(disposition, "filename"))
        assertEquals("3", MediaTypes.parameter(disposition, "size"))
        assertEquals(null, MediaTypes.parameter(disposition, "filename*"))
        assertEquals("abc", MediaTypes.parameter("multipart/form-data; boundary=abc", "boundary"))
        assertEquals("a b", MediaTypes.parameter("multipart/form-data;boundary=\"a b\"", "BOUNDARY"))
    }

    private fun multipart(name: String, content: ByteArray): ByteArray =
        "--bx\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$name.bin\"\r\n\r\n".toByteArray() + content + "\r\n--bx--\r\n".toByteArray()

    private fun stream(body: ByteArray, chunk: Int = 1000, length: Long? = null): RequestBodyStream {
        val chunks = body.asList().chunked(chunk).map { it.toByteArray() }.asFlow()
        return object : RequestBodyStream, Flow<ByteArray> by chunks {
            override val contentLength = length
        }
    }

    private companion object {
        const val MULTIPART = "multipart/form-data; boundary=bx"
        const val SAMPLE = "--bx\r\nContent-Disposition: form-data; name=\"k\"\r\n\r\nv\r\n" +
            "--bx\r\nContent-Disposition: form-data; name=\"f\"; filename=\"f.txt\"\r\n\r\na\r\n--bx-b\r\n--bx--"
    }
}
