package io.vaxcer.test

import io.vaxcer.mail.MailBody
import io.vaxcer.mail.MailMessage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordingMailSenderTest {
    @Test
    fun `records messages in order and keeps snapshots after clearing`() = runBlocking {
        val sender = RecordingMailSender()
        val first = MailMessage(
            from = "sender@example.com",
            to = listOf("recipient@example.com"),
            subject = "Welcome",
            html = MailBody.Template("welcome"),
        )
        val second = first.copy(subject = "Reminder")

        sender.send(first)
        val snapshot = sender.sentMessages
        sender.send(second)

        assertEquals(listOf(first), snapshot)
        assertEquals(listOf(first, second), sender.sentMessages)
        sender.clear()
        assertTrue(sender.sentMessages.isEmpty())
    }
}
