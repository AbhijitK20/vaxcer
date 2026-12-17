package org.vaxcer.web.mvc

import io.mockk.every
import io.mockk.mockk
import org.vaxcer.web.annotation.Consumes
import org.vaxcer.web.annotation.PostMapping
import org.vaxcer.web.annotation.RequestBody
import org.vaxcer.web.error.BindingException
import org.vaxcer.web.error.ResponseStatusException
import org.vaxcer.web.http.HttpHeaders
import org.vaxcer.web.http.HttpRequest
import org.vaxcer.web.http.MediaType
import org.vaxcer.web.json.JacksonJsonCodec
import org.vaxcer.web.json.defaultJsonMapper
import org.vaxcer.web.routing.Router
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.dataformat.cbor.CBORMapper
import tools.jackson.dataformat.smile.SmileMapper
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KType
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ConsumesTest {
    data class Address(val city: String, val zip: String?)
    data class Contact(val name: String, val address: Address?, val tags: List<String> = emptyList(), val balance: Int = 0)

    private val kim = Contact("김", Address("Seoul", null), listOf("a", "b"), -5)
    private var received: Any? = null

    private suspend fun post(controller: Any, path: String, contentType: String?, body: ByteArray, vararg readers: MessageBodyReader): Any? {
        received = null
        val routes = ControllerRegistrar(Router(), JacksonJsonCodec(defaultJsonMapper()), customBodyReaders = readers.toList()).register(controller)
        routes.single { it.pattern.raw == path }.handler.handle(mockk<HttpRequest> {
            every { headers } returns HttpHeaders().apply { contentType?.let { set("Content-Type", it) } }
            every { this@mockk.body } returns body
            every { bodyAsText() } returns body.decodeToString()
        })
        return received
    }

    @Consumes(MediaType.APPLICATION_XML, MediaType.APPLICATION_JSON, MediaType.APPLICATION_YAML, MediaType.APPLICATION_CBOR, MediaType.APPLICATION_SMILE)
    inner class Contacts {
        @PostMapping("/one") fun one(@RequestBody contact: Contact) { received = contact }
        @PostMapping("/many") fun many(@RequestBody contacts: List<Contact>) { received = contacts }
        @PostMapping("/text") fun text(@RequestBody text: String) { received = text }
        @PostMapping("/atom") @Consumes("application/atom+xml") fun atom(@RequestBody contact: Contact) { received = contact }
    }

    inner class JsonOnly {
        @PostMapping("/one") fun one(@RequestBody contact: Contact) { received = contact }
    }

    private val xml = "<Contact><name>김</name><address><city>Seoul</city></address><tags><tags>a</tags><tags>b</tags></tags><balance>-5</balance></Contact>"
    private val yaml = "name: 김\naddress:\n  city: Seoul\ntags: [a, b]\nbalance: -5\n"

    @Test
    fun `the Content-Type selects the reader for a listed format`() = runTest {
        val bodies = mapOf(
            "application/xml; charset=UTF-8" to xml.toByteArray(),
            "application/yaml" to yaml.toByteArray(),
            "APPLICATION/JSON" to defaultJsonMapper().writeValueAsBytes(kim),
            "application/cbor" to CBORMapper().writeValueAsBytes(mapOf("name" to "김", "address" to mapOf("city" to "Seoul"), "tags" to listOf("a", "b"), "balance" to -5)),
            "application/x-jackson-smile" to SmileMapper().writeValueAsBytes(mapOf("name" to "김", "address" to mapOf("city" to "Seoul"), "tags" to listOf("a", "b"), "balance" to -5)),
        )
        for ((type, body) in bodies) assertEquals(kim, post(Contacts(), "/one", type, body), type)
        assertEquals(kim, post(Contacts(), "/one", null, xml.toByteArray()))
        assertEquals(kim, post(Contacts(), "/atom", "application/atom+xml", xml.toByteArray()))
        assertEquals(listOf(Contact("Lee", null)), post(Contacts(), "/many", "application/xml", "<List><item><name>Lee</name></item></List>".toByteArray()))
    }

    @Test
    fun `a Content-Type that is not listed returns 415`() = runTest {
        val cases = listOf(
            Triple(Contacts(), "/one", "text/csv"),
            Triple(Contacts(), "/text", "text/plain"),
            Triple(Contacts(), "/atom", "application/json"),
            // An XML module on the classpath does not make existing JSON handlers accept XML.
            Triple(JsonOnly(), "/one", "application/xml"),
        )
        for ((controller, path, type) in cases) {
            val error = assertFailsWith<ResponseStatusException>("$path $type") { post(controller, path, type, xml.toByteArray()) }
            assertEquals(415, error.status.code)
        }
    }

    @Test
    fun `malformed input returns 400 and names the property`() = runTest {
        for ((type, body) in listOf("application/xml" to "<Contact><name>", "application/yaml" to "name: [", "application/cbor" to "\u007f")) {
            assertFailsWith<BindingException>(type) { post(Contacts(), "/one", type, body.toByteArray()) }
        }
        val error = assertFailsWith<BindingException> { post(Contacts(), "/one", "application/yaml", "name: a\nbalance: many".toByteArray()) }
        assertContains(error.message.orEmpty(), "'balance'")
    }

    @Test
    fun `XML input cannot read files or expand entities`(@TempDir directory: Path) = runTest {
        val secret = Files.writeString(directory.resolve("secret.txt"), "top-secret")
        val external = """<!DOCTYPE c [<!ENTITY x SYSTEM "${secret.toUri()}">]><Contact><name>&x;</name></Contact>"""
        val bomb = buildString {
            append("<!DOCTYPE c [<!ENTITY e0 \"aaaaaaaaaa\">")
            for (i in 1..9) append("<!ENTITY e$i \"${"&e${i - 1};".repeat(10)}\">")
            append("]><Contact><name>&e9;</name></Contact>")
        }
        for (attack in listOf(external, bomb)) {
            val result = runCatching { post(Contacts(), "/one", "application/xml", attack.toByteArray()) }
            result.exceptionOrNull()?.let { assertEquals(BindingException::class, it::class) }
            val name = (result.getOrNull() as Contact?)?.name.orEmpty()
            assertEquals("", name, "The entity must not be expanded")
        }
    }

    inner class Anything { @PostMapping("/a") @Consumes(MediaType.APPLICATION_YAML) fun read(@RequestBody body: Map<String, Any?>) { received = body } }

    @Test
    fun `YAML input cannot create arbitrary classes or expand nested aliases`() = runTest {
        val bomb = "a0: &a0 [x, x]\n" + (1..30).joinToString("\n") { "a$it: &a$it [*a${it - 1}, *a${it - 1}]" }
        val result = runCatching { post(Anything(), "/a", "application/yaml", bomb.toByteArray()) }
        result.exceptionOrNull()?.let { assertEquals(BindingException::class, it::class) }
        assertEquals(true, result.getOrNull().toString().length < 10_000)
        val tagged = runCatching { post(Anything(), "/a", "application/yaml", "a: !!java.io.File [/etc/passwd]".toByteArray()) }.getOrNull() as Map<*, *>?
        assertEquals(true, tagged?.get("a") !is java.io.File)
    }

    class UnknownFormat { @PostMapping("/a") @Consumes("application/unknown") fun read(@RequestBody body: Contact) = Unit }
    class CsvBody { @PostMapping("/a") @Consumes("text/csv") fun read(@RequestBody body: List<Contact>) = Unit }
    class StreamFromXml { @PostMapping("/a") @Consumes("application/xml") fun read(@RequestBody body: Flow<Contact>) = Unit }
    class Wildcard { @PostMapping("/a") @Consumes("*/*") fun read(@RequestBody body: String) = Unit }

    @Test
    fun `registration rejects a format that the parameter type cannot be read from`() = runTest {
        for (controller in listOf(UnknownFormat(), CsvBody(), StreamFromXml(), Wildcard())) {
            val error = assertFailsWith<IllegalStateException>(controller::class.simpleName) { post(controller, "/a", null, ByteArray(0)) }
            assertContains(error.message.orEmpty(), "${controller::class.simpleName}.read()")
        }
    }

    @Test
    fun `a registered reader replaces a built-in format but not JSON`() = runTest {
        class FixedReader(override val mediaTypes: List<String>) : MessageBodyReader {
            override fun read(bytes: ByteArray, type: KType, contentType: String) = Contact("custom", null)
        }
        assertEquals(Contact("custom", null), post(Contacts(), "/one", "application/xml", xml.toByteArray(), FixedReader(listOf("application/xml"))))
        assertFailsWith<IllegalStateException> { post(Contacts(), "/one", null, xml.toByteArray(), FixedReader(listOf("application/json"))) }
    }
}
