package org.vaxcer.test

import org.vaxcer.mail.MailBody
import org.vaxcer.mail.MailMessage
import org.vaxcer.mail.MailSender

/** Records messages for assertions without connecting to SMTP or rendering templates. */
public class RecordingMailSender : MailSender {
    private val messages = mutableListOf<MailMessage>()

    /** Returns a snapshot of the recorded messages in the order they were recorded. */
    public val sentMessages: List<MailMessage> get() = synchronized(messages) { messages.toList() }

    override suspend fun send(message: MailMessage) {
        val snapshot = message.copy(
            to = message.to.toList(),
            cc = message.cc.toList(),
            bcc = message.bcc.toList(),
            attachments = message.attachments.toList(),
            inlineImages = message.inlineImages.toList(),
            plainText = message.plainText.snapshot(),
            html = message.html.snapshot(),
        )
        synchronized(messages) { messages.add(snapshot) }
    }

    private fun MailBody?.snapshot(): MailBody? =
        if (this is MailBody.Template) copy(model = model.toMap()) else this

    /** Removes all recorded messages. */
    public fun clear() {
        synchronized(messages) { messages.clear() }
    }
}
