package org.vaxcer.mail

/** Sends email. Inject this Vaxel into the code that sends messages. */
public fun interface MailSender {
    /**
     * Submits [message] to the SMTP server and waits for acceptance. The default sender uses the blocking worker pool.
     * A successful call means the server accepted the message for delivery.
     *
     * @throws MailSendException if message preparation or SMTP submission fails in the mail provider
     * @throws IllegalStateException if the message uses a template and there is no template engine
     */
    public suspend fun send(message: MailMessage)
}

/** A failure reported by the mail provider while preparing or submitting a message. */
public class MailSendException internal constructor(cause: Throwable) :
    RuntimeException("Could not send the email message", cause)
