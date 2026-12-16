package io.vaxcer.test

import io.vaxcer.mail.MailMessage
import io.vaxcer.mail.MailSender

/** Records messages for assertions without connecting to SMTP or rendering templates. */
public class RecordingMailSender : MailSender {
    private val messages = mutableListOf<MailMessage>()

    /** Returns a snapshot of the recorded messages in the order they were recorded. */
    public val sentMessages: List<MailMessage> get() = synchronized(messages) { messages.toList() }

    override suspend fun send(message: MailMessage) {
        synchronized(messages) { messages.add(message) }
    }

    /** Removes all recorded messages. */
    public fun clear() {
        synchronized(messages) { messages.clear() }
    }
}
