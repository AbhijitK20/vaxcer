package org.vaxcer.test

import org.vaxcer.mail.MailBody
import org.vaxcer.mail.MailMessage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecordingMailSenderTest {
    @Test
    fun `records recipient lists and template entries as they were at submission`() = runBlocking {
        val sender = RecordingMailSender()
        val recipients = mutableListOf("first@example.com")
        val model = mutableMapOf("name" to "First")
        val body = MailBody.Template("welcome", model)
        sender.send(MailMessage("sender@example.com", recipients, "Welcome", body, body, recipients, recipients))
        recipients.clear()
        model["name"] = "Second"

        val recorded = sender.sentMessages.single()
        for (addresses in listOf(recorded.to, recorded.cc, recorded.bcc)) {
            assertEquals(listOf("first@example.com"), addresses)
        }
        val expected = MailBody.Template("welcome", mapOf("name" to "First"))
        assertEquals(expected, recorded.plainText)
        assertEquals(expected, recorded.html)
    }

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
