package org.vaxcer.mail

import org.vaxcer.web.template.TemplateEngine
import jakarta.mail.Message.RecipientType
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.internet.ContentType
import jakarta.mail.internet.MimeMessage
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.Properties
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MimeMessageTest {
    private val session = Session.getInstance(Properties())

    @Test
    fun `plain mail preserves UTF-8 and each recipient type`() {
        val message = encode(
            mail(plainText = MailBody.Text("Café")).copy(
                to = listOf("one@example.com", "two@example.com"),
                cc = listOf("cc@example.com"),
                bcc = listOf("bcc@example.com"),
                subject = "Résumé",
            ),
        )

        assertTrue(message.isMimeType("text/plain"))
        assertEquals("Café", message.content)
        assertEquals("Résumé", message.subject)
        assertEquals(listOf("one@example.com", "two@example.com"), message.getRecipients(RecipientType.TO).map { it.toString() })
        assertEquals("cc@example.com", message.getRecipients(RecipientType.CC).single().toString())
        assertEquals("bcc@example.com", message.getRecipients(RecipientType.BCC).single().toString())
    }

    @Test
    fun `attachments wrap alternatives and inline images stay with the HTML body`() {
        val attachmentBytes = byteArrayOf(0, 42, -1)
        val imageBytes = byteArrayOf(-119, 80, 78, 71)
        val markup = "<p>Café</p><img src=\"cid:logo@example.com\">"
        val message = encode(
            mail(plainText = MailBody.Text("Café"), html = MailBody.Text(markup)).copy(
                attachments = listOf(MailAttachment("résumé.bin", "application/octet-stream", attachmentBytes)),
                inlineImages = listOf(MailInlineImage("logo@example.com", "image/png", imageBytes)),
            ),
        )

        val mixed = multipart(message, "mixed")
        val alternative = multipart(mixed.getBodyPart(0), "alternative")
        val text = alternative.getBodyPart(0)
        assertTrue(text.isMimeType("text/plain"))
        assertEquals("Café", text.content)

        val htmlPart = alternative.getBodyPart(1)
        assertEquals("text/html", ContentType(htmlPart.contentType).getParameter("type"))
        val related = multipart(htmlPart, "related")
        assertTrue(related.getBodyPart(0).isMimeType("text/html"))
        assertEquals(markup, related.getBodyPart(0).content)
        val image = related.getBodyPart(1)
        assertTrue(image.isMimeType("image/png"))
        assertEquals(Part.INLINE, image.disposition)
        assertEquals("<logo@example.com>", image.getHeader("Content-ID").single())
        assertContentEquals(imageBytes, image.inputStream.use { it.readBytes() })

        val attachment = mixed.getBodyPart(1)
        assertTrue(attachment.isMimeType("application/octet-stream"))
        assertEquals("résumé.bin", attachment.fileName)
        assertEquals(Part.ATTACHMENT, attachment.disposition)
        assertContentEquals(attachmentBytes, attachment.inputStream.use { it.readBytes() })
    }

    @Test
    fun `HTML only templates render with the supplied model`() {
        val mail = mail(html = MailBody.Template("welcome", mapOf("name" to "Sam")))
        val engine = TemplateEngine { template, model ->
            assertEquals("welcome", template)
            "<p>Hello ${model.getValue("name")}</p>"
        }

        val message = encode(mail, engine)
        assertTrue(message.isMimeType("text/html"))
        assertEquals("<p>Hello Sam</p>", message.content)
        assertFailsWith<IllegalStateException> { encode(mail) }
    }

    @Test
    fun `inline images require an HTML body and unique content IDs`() {
        val logo = MailInlineImage("logo", "image/png", byteArrayOf(1))

        assertFailsWith<IllegalArgumentException> {
            mail(plainText = MailBody.Text("Welcome")).copy(inlineImages = listOf(logo))
        }
        assertFailsWith<IllegalArgumentException> {
            mail(html = MailBody.Text("<img src=\"cid:logo\">")).copy(inlineImages = listOf(logo, logo))
        }
    }

    private fun mail(plainText: MailBody? = null, html: MailBody? = null) = MailMessage(
        from = "sender@example.com",
        to = listOf("recipient@example.com"),
        subject = "Welcome",
        plainText = plainText,
        html = html,
    )

    private fun encode(mail: MailMessage, engine: TemplateEngine? = null): MimeMessage {
        val output = ByteArrayOutputStream()
        mail.toMimeMessage(session, engine).writeTo(output)
        return MimeMessage(session, output.toByteArray().inputStream())
    }

    private fun multipart(part: Part, subtype: String): Multipart {
        assertTrue(part.isMimeType("multipart/$subtype"))
        return assertIs<Multipart>(part.content).also { assertEquals(2, it.count) }
    }
}
