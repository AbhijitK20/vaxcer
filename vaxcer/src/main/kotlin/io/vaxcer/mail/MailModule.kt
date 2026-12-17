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

        container.register(VaxelDefinition("mailSender", MailSender::class, fallback = true, source = "Vaxcer default") { resolver ->
            val properties = environment.bind<MailProperties>("vaxcer.mail")
            val templates = resolver.resolve(InjectionPoint(TemplateEngine::class, optional = true))
            // Load Jakarta Mail only if the application uses the fallback sender.
            try {
                SmtpMailSender(properties, templates)
            } catch (e: NoClassDefFoundError) {
                throw IllegalStateException("The default MailSender requires Jakarta Mail. Add org.eclipse.angus:angus-mail", e)
            } catch (e: IllegalStateException) {
                throw IllegalStateException("Could not initialize Jakarta Mail. Add an SMTP provider such as org.eclipse.angus:angus-mail", e)
            }
        })
    }
}
