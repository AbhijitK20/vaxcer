package org.vaxcer.data.json

import org.vaxcer.data.SqlJson
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class JacksonColumnsTest {
    data class Tag(val label: String)

    @Test
    fun `when JSON contains nested generic values then decoding preserves their element type`() {
        val value = mapOf("tags" to listOf(Tag("a.b")))
        val document = value.toSqlJson()
        assertEquals(value, document.decode<Map<String, List<Tag>>>())
    }

    @Test
    fun `when the JSON document is null then only a nullable target accepts it`() {
        val document = (null as String?).toSqlJson()
        assertEquals(SqlJson("null"), document)
        assertNull(document.decode<String?>())
        assertFailsWith<IllegalArgumentException> { document.decode<String>() }
    }
}
