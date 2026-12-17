package org.vaxcer.test

import org.vaxcer.core.container.VaxelContainer
import org.vaxcer.core.env.Environment
import org.vaxcer.graphql.GraphQlModule
import org.vaxcer.mail.MailModule
import org.vaxcer.mail.MailSender
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame

// The test support module depends on the application without the GraphQL engine or Jakarta Mail.
class OptionalModulesTest {
    @Test
    fun `disabled GraphQL skips engine checks and endpoint registration`() {
        VaxelContainer().use { container ->
            GraphQlModule().configure(container)
            assertFalse(container.vaxelDefinitions.any { it.name == "graphQlEndpoint" })
        }
    }

    @Test
    fun `enabled GraphQL reports the missing engine`() {
        VaxelContainer(Environment.of("vaxcer.graphql.enabled" to "true")).use { container ->
            val error = assertFailsWith<IllegalStateException> { GraphQlModule().configure(container) }
            assertIs<ClassNotFoundException>(error.cause)
            assertContains(error.message.orEmpty(), "com.graphql-java:graphql-java")
            assertContains(error.message.orEmpty(), "org.jetbrains.kotlinx:kotlinx-coroutines-reactive")
        }
    }

    @Test
    fun `a custom sender replaces the SMTP fallback without Jakarta Mail`() {
        VaxelContainer(Environment.of("vaxcer.mail.host" to "smtp.example.com")).use { container ->
            MailModule().configure(container)
            assertContains(container.vaxelNames, "mailSender")
            val sender = RecordingMailSender()
            container.registerInstance("customSender", sender)
            container.refresh()
            assertSame(sender, container.get<MailSender>())
        }
    }
}
