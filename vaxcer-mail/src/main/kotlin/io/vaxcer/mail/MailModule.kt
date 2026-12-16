package io.vaxcer.mail

import io.vaxcer.core.VaxcerModule
import io.vaxcer.core.container.InjectionPoint
import io.vaxcer.core.container.VaxelContainer
import io.vaxcer.core.container.VaxelDefinition
import io.vaxcer.web.template.TemplateEngine

/** Registers a fallback [MailSender] when `vaxcer.mail.host` is set. */
public class MailModule : VaxcerModule {
    override val name: String = "mail"

    override fun configure(container: VaxelContainer) {
        val environment = container.environment
        if (environment["vaxcer.mail.host"] == null) return

        container.register(VaxelDefinition("mailSender", MailSender::class, fallback = true, source = "vaxcer-mail") { resolver ->
            SmtpMailSender(
                environment.bind<MailProperties>("vaxcer.mail"),
                resolver.resolve(InjectionPoint(TemplateEngine::class, optional = true)),
            )
        })
    }
}
