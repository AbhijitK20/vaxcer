package org.vaxcer.mail

import org.vaxcer.web.template.TemplateEngine
import jakarta.activation.DataHandler
import jakarta.mail.Message.RecipientType
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.internet.ContentType
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.internet.MimePart
import jakarta.mail.util.ByteArrayDataSource

private const val UTF_8 = "UTF-8"

internal fun MailMessage.toMimeMessage(session: Session, engine: TemplateEngine?): MimeMessage = MimeMessage(session).apply {
    setFrom(mailbox(this@toMimeMessage.from))
    addRecipients(RecipientType.TO, to.map(::mailbox).toTypedArray())
    addRecipients(RecipientType.CC, cc.map(::mailbox).toTypedArray())
    addRecipients(RecipientType.BCC, bcc.map(::mailbox).toTypedArray())
    setSubject(this@toMimeMessage.subject, UTF_8)

    val text = plainText?.render(engine)
    val markup = html?.render(engine)
    if (attachments.isEmpty()) {
        setBody(text, markup, inlineImages)
    } else {
        setContent(MimeMultipart("mixed").apply {
            addBodyPart(MimeBodyPart().apply { setBody(text, markup, inlineImages) })
            for (attachment in attachments) {
                addBodyPart(MimeBodyPart().apply {
                    dataHandler = dataHandler(attachment.content, ContentType(attachment.contentType))
                    fileName = attachment.fileName
                    disposition = Part.ATTACHMENT
                })
            }
        })
    }
    saveChanges()
}

private fun mailbox(value: String): InternetAddress {
    requireSingleLine(value, "Email address")
    return InternetAddress(value, true).apply {
        require(!isGroup) { "Each email address must be a single mailbox" }
        validate()
    }
}

private fun MailBody.render(engine: TemplateEngine?): String = when (this) {
    is MailBody.Text -> value
    is MailBody.Template -> checkNotNull(engine) { "An email template requires a TemplateEngine Vaxel" }.render(name, model)
}

private fun MimePart.setBody(text: String?, html: String?, images: List<MailInlineImage>) {
    when {
        html == null -> setText(checkNotNull(text), UTF_8, "plain")
        text == null -> setHtmlBody(html, images)
        else -> setContent(MimeMultipart("alternative").apply {
            addBodyPart(MimeBodyPart().apply { setText(text, UTF_8, "plain") })
            addBodyPart(MimeBodyPart().apply { setHtmlBody(html, images) })
        })
    }
}

private fun MimePart.setHtmlBody(html: String, images: List<MailInlineImage>) {
    if (images.isEmpty()) {
        setText(html, UTF_8, "html")
        return
    }

    val related = object : MimeMultipart("related") {
        override fun getContentType(): String = ContentType(super.getContentType()).apply {
            setParameter("type", "text/html")
        }.toString()
    }
    related.addBodyPart(MimeBodyPart().apply { setText(html, UTF_8, "html") })
    for (image in images) {
        related.addBodyPart(MimeBodyPart().apply {
            val type = ContentType(image.contentType)
            require(type.primaryType.equals("image", ignoreCase = true)) { "An inline image requires an image content type" }
            dataHandler = dataHandler(image.content, type)
            contentID = "<${image.contentId}>"
            disposition = Part.INLINE
        })
    }
    setContent(related)
}

private fun dataHandler(content: ByteArray, contentType: ContentType): DataHandler =
    DataHandler(ByteArrayDataSource(content, contentType.toString()))
