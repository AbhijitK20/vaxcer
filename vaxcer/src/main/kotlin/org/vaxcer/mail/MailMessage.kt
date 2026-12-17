package org.vaxcer.mail

/**
 * An email with one sender, one or more recipients, and at least one body. Each address is a single mailbox.
 * When both bodies are present, mail clients can choose which to show. Inline images require an HTML body.
 */
public data class MailMessage(
    val from: String,
    val to: List<String>,
    val subject: String,
    val plainText: MailBody? = null,
    val html: MailBody? = null,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val attachments: List<MailAttachment> = emptyList(),
    val inlineImages: List<MailInlineImage> = emptyList(),
) {
    init {
        require(to.isNotEmpty() || cc.isNotEmpty() || bcc.isNotEmpty()) { "An email requires at least one recipient" }
        require(plainText != null || html != null) { "An email requires a plain text or HTML body" }
        require(html != null || inlineImages.isEmpty()) { "Inline images require an HTML body" }
        require(inlineImages.map { it.contentId }.distinct().size == inlineImages.size) { "Inline image content IDs must be unique" }
        requireSingleLine(subject, "Email subject")
    }
}

/** The content of a plain text or HTML body. */
public sealed interface MailBody {
    /** Uses [value] as the body. */
    public data class Text(val value: String) : MailBody

    /** Renders [name] with [model] using the application's `TemplateEngine` Vaxel. */
    public data class Template(val name: String, val model: Map<String, Any?> = emptyMap()) : MailBody
}

/** An in-memory attachment with a filename and a MIME content type. */
public class MailAttachment(
    public val fileName: String,
    public val contentType: String,
    content: ByteArray,
) {
    private val bytes = content.copyOf()

    /** Returns a copy of the attachment data. */
    public val content: ByteArray get() = bytes.copyOf()

    init {
        require(fileName.isNotBlank()) { "An attachment requires a filename" }
        requireSingleLine(fileName, "Attachment filename")
        requireSingleLine(contentType, "Attachment content type")
    }
}

/** An in-memory image. Reference [contentId] in HTML with `src="cid:..."`. */
public class MailInlineImage(
    public val contentId: String,
    public val contentType: String,
    content: ByteArray,
) {
    private val bytes = content.copyOf()

    /** Returns a copy of the image data. */
    public val content: ByteArray get() = bytes.copyOf()

    init {
        require(contentId.isNotEmpty() && contentId.all { it in '!'..'~' && it != '<' && it != '>' }) {
            "An inline image requires a content ID without spaces or angle brackets"
        }
        requireSingleLine(contentType, "Inline image content type")
    }
}

internal fun requireSingleLine(value: String, field: String) {
    require('\r' !in value && '\n' !in value) { "$field must be a single line" }
}
