package org.vaxcer.web.mvc

import org.junit.jupiter.api.Test
import java.nio.charset.Charset
import java.nio.charset.UnsupportedCharsetException
import kotlin.reflect.typeOf
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class CsvBodyWriterTest {
    private data class Row(val name: String)

    private val writer = CsvBodyWriter()

    @Test
    fun `the declared charset applies to CSV rows`() {
        val bytes = writer.write(listOf(Row("Привет")), typeOf<List<Row>>(), "text/csv; charset=windows-1251")
        assertContentEquals("name\nПривет\n".toByteArray(Charset.forName("windows-1251")), bytes)
    }

    @Test
    fun `a quoted charset applies to a single CSV object`() {
        val bytes = writer.write(Row("한글"), typeOf<Row>(), "text/csv; header=present; Charset=\"EUC-KR\"")
        assertContentEquals("name\n한글\n".toByteArray(Charset.forName("EUC-KR")), bytes)
    }

    @Test
    fun `CSV defaults to UTF-8 without a charset`() {
        val bytes = writer.write(Row("한글"), typeOf<Row>(), "text/csv")
        assertContentEquals("name\n한글\n".encodeToByteArray(), bytes)
    }

    @Test
    fun `an empty list uses the declared charset for the header`() {
        val bytes = writer.write(emptyList<Row>(), typeOf<List<Row>>(), "text/csv; charset=UTF-16LE")
        assertContentEquals("name\n".toByteArray(Charsets.UTF_16LE), bytes)
    }

    @Test
    fun `the writer rejects an unsupported charset`() {
        assertFailsWith<UnsupportedCharsetException> {
            writer.write(Row("test"), typeOf<Row>(), "text/csv; charset=unknown-charset")
        }
    }
}
