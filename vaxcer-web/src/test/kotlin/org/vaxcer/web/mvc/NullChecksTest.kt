package org.vaxcer.web.mvc

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Test
import org.vaxcer.web.annotation.RequestBody
import org.vaxcer.web.error.BindingException
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.json.JsonCodec
import org.vaxcer.web.json.KotlinxJsonCodec
import java.lang.reflect.Type
import kotlin.properties.Delegates
import kotlin.reflect.KFunction
import kotlin.reflect.KType
import kotlin.reflect.full.valueParameters
import kotlin.reflect.typeOf
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@Suppress("UNUSED_PARAMETER")
class NullChecksTest {
    @Serializable
    data class Group<T>(val name: T)

    @Serializable
    data class Wrapped(val member: Group<String>)

    @Serializable
    data class Tags(val tags: List<String>)

    @Serializable
    data class Labeled<T>(@SerialName("display_name") val label: T)

    @Serializable
    class Settable<T> {
        var items: List<T> = emptyList()
        var observed: List<T> by Delegates.observable(emptyList()) { _, _, _ -> }
    }

    data class Page<T>(val items: List<T> = emptyList(), val next: T? = null)
    data class Node<T>(val value: T, val children: List<Node<T>> = emptyList())
    data class Plain(val id: Long, val note: String?)

    private fun names(@RequestBody body: List<String>) {}
    private fun optionalNames(@RequestBody body: List<String?>) {}
    private fun wrapped(@RequestBody body: Wrapped) {}
    private fun tagged(@RequestBody body: Tags) {}
    private fun labeled(@RequestBody body: Labeled<String>) {}
    private fun settable(@RequestBody body: Settable<String>) {}
    private fun records(@RequestBody body: Flow<Group<String>>) {}
    private fun optionalRecords(@RequestBody body: Flow<Group<String?>?>) {}

    private val codec = KotlinxJsonCodec()

    private suspend fun bind(handler: KFunction<*>, json: String, reader: JsonCodec = codec): Any? {
        val parameter = MethodParameter(handler.valueParameters.single(), handler.name)
        val binder = requireNotNull(BuiltinArgumentResolver(reader).binderFor(parameter))
        return binder.bind(mockk<HttpRequest> {
            every { headers } returns HttpHeaders()
            every { body } returns json.encodeToByteArray()
            every { bodyStream } returns null
        })
    }

    @Test
    fun `buffered JSON preserves type arguments and reports the serialized path`() = runTest {
        for ((handler, json, path) in listOf(
            Triple(::names, "[null]", "[0]"),
            Triple(::wrapped, """{"member":{"name":null}}""", "member.name"),
            Triple(::tagged, """{"tags":[null]}""", "tags[0]"),
            Triple(::labeled, """{"display_name":null}""", "display_name"),
            Triple(::settable, """{"items":[null]}""", "items[0]"),
        )) {
            val error = assertFailsWith<BindingException>(handler.name) { bind(handler, json) }
            assertContains(error.reason.orEmpty(), "'$path'")
        }
        assertEquals(listOf("a", null), bind(::optionalNames, """["a",null]"""))
        assertEquals(emptyList<Any>(), (bind(::settable, "{}") as Settable<*>).items)
    }

    @Test
    fun `a codec that reads a Java type cannot pass a null to a non-nullable type argument`() = runTest {
        val reader = object : JsonCodec {
            override fun read(bytes: ByteArray, type: Type): Any = listOf("a", null)
            override fun write(value: Any?): ByteArray = error("unused")
        }
        val json = """["a",null]"""
        val error = assertFailsWith<BindingException> { bind(::names, json, reader) }
        assertContains(error.reason.orEmpty(), "'[1]'")
        assertEquals(listOf("a", null), bind(::optionalNames, json, reader))
    }

    @Test
    fun `NDJSON checks each record during collection and preserves nullable records`() = runTest {
        val reader = object : JsonCodec {
            override fun read(bytes: ByteArray, type: Type): Any =
                if (bytes.decodeToString() == """{"name":null}""") Group(null) else Group("a")
            override fun write(value: Any?): ByteArray = error("unused")
        }
        val json = "{\"name\":\"a\"}\n{\"name\":null}\n"
        for (source in listOf(codec, reader)) {
            val stream = bind(::records, json, source) as Flow<*>
            val received = mutableListOf<Any?>()
            val error = assertFailsWith<BindingException> { stream.toList(received) }
            assertEquals(listOf<Any?>(Group("a")), received)
            assertContains(error.reason.orEmpty(), "line 2")
            assertContains(error.reason.orEmpty(), "'name'")
        }
        val nullable = bind(::optionalRecords, json + "null\n") as Flow<*>
        assertEquals(listOf(Group("a"), Group(null), null), nullable.toList())
    }

    @Test
    fun `decoded generic values are checked recursively without exposing map keys`() {
        val checks = NullChecks()
        fun invalidPath(type: KType, value: Any): String? = requireNotNull(checks.forType(type)).find(value)
        assertEquals(".display_name", invalidPath(typeOf<Labeled<String>>(), Labeled(null)))
        assertEquals(".items[0]", invalidPath(typeOf<Settable<String>>(), Settable<String?>().apply { items = listOf(null) }))
        assertEquals(".items[1][0]", invalidPath(typeOf<Page<List<String>>>(), Page(listOf(listOf("a"), listOf(null)))))
        assertEquals(".children[0].value", invalidPath(typeOf<Node<String>>(), Node<String?>("a", listOf(Node(null)))))
        assertEquals("[*][1]", invalidPath(typeOf<Map<String, List<Int>>>(), mapOf("private" to listOf(1, null))))
        assertEquals("[0]", invalidPath(typeOf<Array<String>>(), arrayOfNulls<String>(1)))
        assertNull(invalidPath(typeOf<Page<String>>(), Page<String>()))
        assertNull(checks.forType(typeOf<Plain>()))
        assertNull(checks.forType(typeOf<Map<String, Any?>>()))
    }
}
