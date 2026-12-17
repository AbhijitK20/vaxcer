package org.vaxcer.mail

import jakarta.mail.Address
import jakarta.mail.Message
import jakarta.mail.MessagingException
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.MimeMessage
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class SmtpMailSenderTest {
    private val sender = SmtpMailSender(MailProperties("smtp.example.com"), null)
    private val session = Session.getInstance(Properties())
    private val message = MimeMessage(session).apply { setRecipients(Message.RecipientType.TO, "user@example.com") }
    private val closeFailure = MessagingException("QUIT failed")

    @Test
    fun `an accepted submission stays successful when closing fails`() {
        sender.submit(transport(), message)
    }

    @Test
    fun `a submission failure retains the close failure as suppressed`() {
        val rejected = MessagingException("Message rejected")
        val failure = assertFailsWith<MessagingException> { sender.submit(transport(rejected), message) }
        assertSame(rejected, failure)
        assertSame(closeFailure, failure.suppressed.single())
    }

    private fun transport(rejection: MessagingException? = null) = object : Transport(session, null) {
        override fun connect(host: String, port: Int, user: String?, password: String?) = Unit

        override fun sendMessage(message: Message, addresses: Array<out Address>) {
            assertEquals("user@example.com", addresses.single().toString())
            if (rejection != null) throw rejection
        }

        override fun close(): Unit = throw closeFailure
    }
}
