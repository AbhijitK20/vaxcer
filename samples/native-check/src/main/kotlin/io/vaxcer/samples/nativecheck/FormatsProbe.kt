package io.vaxcer.samples.nativecheck

import io.vaxcer.core.Component
import io.vaxcer.web.annotation.Consumes
import io.vaxcer.web.annotation.Controller
import io.vaxcer.web.annotation.GetMapping
import io.vaxcer.web.annotation.PostMapping
import io.vaxcer.web.annotation.Produces
import io.vaxcer.web.annotation.RequestBody
import io.vaxcer.web.annotation.RequestMapping
import io.vaxcer.web.http.MediaType
import io.vaxcer.web.http.ResponseEntity
import io.vaxcer.web.template.TemplateEngine
import io.vaxcer.web.template.View
import kotlinx.coroutines.flow.Flow
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

data class Address(val city: String, val zip: String?)
data class Contact(val name: String, val address: Address?, val tags: List<String>, val since: LocalDate)

/** Request and response formats, whose Jackson modules reach these classes by reflection. */
@Controller
@RequestMapping("/formats")
class FormatsController {
    private val contact = Contact("Kim", Address("Seoul", null), listOf("a", "b"), LocalDate.of(2026, 1, 2))
    private val file = Files.writeString(Files.createTempFile("formats-", ".pdf"), "0123456789")

    @GetMapping("/contact")
    @Produces(
        MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML, MediaType.APPLICATION_YAML,
        MediaType.TEXT_CSV, MediaType.APPLICATION_CBOR, MediaType.APPLICATION_SMILE,
    )
    fun contact(): Contact = contact

    @PostMapping("/contact")
    @Consumes(
        MediaType.APPLICATION_JSON, MediaType.APPLICATION_XML, MediaType.APPLICATION_YAML,
        MediaType.APPLICATION_CBOR, MediaType.APPLICATION_SMILE,
    )
    fun echo(@RequestBody contact: Contact): Contact = contact

    @GetMapping("/file")
    fun file(): ResponseEntity<Path> = ResponseEntity.ok(file).attachment("report.pdf")

    @GetMapping("/zip")
    fun zip(): ResponseEntity<Flow<ByteArray>> = ResponseEntity.zip("files.zip") {
        entry("memo.txt", "hello")
        entry("report.pdf", file)
    }

    @GetMapping("/view")
    fun view(): View = View("page", "name" to "Kim")
}

@Component
class ProbeTemplateEngine : TemplateEngine {
    override fun render(template: String, model: Map<String, Any?>): String = "<h1>$template ${model["name"]}</h1>"
}
