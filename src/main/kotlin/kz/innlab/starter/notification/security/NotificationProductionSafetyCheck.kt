package kz.innlab.starter.notification.security

import kz.innlab.starter.config.ConsoleFallbackProperties
import kz.innlab.starter.config.ProductionProfiles
import kz.innlab.starter.notification.service.ConsoleMailService
import kz.innlab.starter.notification.service.MailService
import org.springframework.beans.factory.InitializingBean
import org.springframework.beans.factory.ObjectProvider

/**
 * The notification module's part of the production fail-fast guard (the core's is
 * `ProductionSafetyConfig`): refuses to start when [MailService] is the console fallback, so
 * outgoing mail from `/api/v1/mail` would be logged instead of sent.
 *
 * Registered only under a production profile ([ProductionProfiles]). Waived by
 * `app.security.console-fallbacks.allow-mail=true` or the blanket
 * `app.security.allow-console-fallbacks=true`.
 */
class NotificationProductionSafetyCheck(
    private val mailService: ObjectProvider<MailService>,
    private val consoleFallbacks: ConsoleFallbackProperties,
    private val allowConsoleFallbacks: Boolean
) : InitializingBean {

    override fun afterPropertiesSet() {
        val problems = mutableListOf<String>()
        if (!allowConsoleFallbacks && !consoleFallbacks.allowMail && mailService.ifAvailable is ConsoleMailService) {
            problems += "MailService is the console fallback — outgoing mail from /api/v1/mail would be " +
                "logged instead of sent; configure mail (app.mail.enabled=true), or set " +
                "app.security.console-fallbacks.allow-mail=true if this application sends no mail"
        }
        check(problems.isEmpty()) {
            "Refusing to start under a production profile (${ProductionProfiles.PROPERTY}) due to unsafe configuration:\n" +
                problems.joinToString("\n") { " - $it" }
        }
    }
}
