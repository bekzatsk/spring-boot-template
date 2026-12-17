package kz.innlab.starter

import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.ConsoleSmsService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.config.ProductionSafetyConfig
import kz.innlab.starter.notification.autoconfigure.NotificationProductionSafetyConfiguration
import kz.innlab.starter.notification.service.ConsoleMailService
import kz.innlab.starter.notification.service.EmailAttachment
import kz.innlab.starter.notification.service.MailService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID

/**
 * The notification module's production check (console `MailService`) next to the core's guard:
 * the mail fallback refuses a production start, is waived on its own switch, and the core's guard
 * leaves it to this module. The core's guard alone is covered by `ProductionSafetyConfigTest` in
 * auth-spring-boot-starter.
 */
class NotificationProductionSafetyTest {

    /** Real provider stand-ins: not the Console* classes the guards reject. */
    private class RealSmsService : SmsService {
        override fun sendCode(phone: String, code: String) = Unit
    }

    private class RealEmailService : EmailService {
        override fun sendCode(to: String, code: String, purpose: String) = Unit
    }

    private class RealMailService : MailService {
        override fun send(
            to: String,
            subject: String,
            textBody: String?,
            htmlBody: String?,
            attachments: List<EmailAttachment>
        ) = Unit

        override fun sendEmail(
            userId: UUID,
            to: String,
            subject: String,
            textBody: String?,
            htmlBody: String?,
            attachments: List<EmailAttachment>
        ): UUID = UUID.randomUUID()
    }

    /** Console fallback on the named channels, real providers everywhere else. */
    private fun runnerWithConsole(vararg channels: Channel) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles("prod") }
        .withUserConfiguration(
            ProductionSafetyConfig::class.java,
            NotificationProductionSafetyConfiguration::class.java
        )
        .withPropertyValues(
            "app.security.jwt.issuer=https://auth.example.test",
            "app.security.jwt.audience=example-api"
        )
        .withBean(
            SmsService::class.java,
            { if (Channel.SMS in channels) ConsoleSmsService() else RealSmsService() }
        )
        .withBean(
            EmailService::class.java,
            { if (Channel.EMAIL in channels) ConsoleEmailService() else RealEmailService() }
        )
        .withBean(
            MailService::class.java,
            { if (Channel.MAIL in channels) ConsoleMailService() else RealMailService() }
        )

    private enum class Channel { SMS, EMAIL, MAIL }

    /**
     * The guard's messages sit on a nested IllegalStateException, so an assertion on the top-level
     * failure's own message would pass no matter what the guard reported.
     */
    private fun stackTraceOf(failure: Throwable?): String =
        StringWriter().also { checkNotNull(failure).printStackTrace(PrintWriter(it)) }.toString()

    @Test
    fun `refuses to start when the console mail fallback is serving traffic`() {
        runnerWithConsole(Channel.MAIL).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("MailService is the console fallback")
            assertThat(context.startupFailure).hasStackTraceContaining(
                "Refusing to start under a production profile (app.security.production-profiles)"
            )
        }
    }

    @Test
    fun `the mail fallback can be waived on its own`() {
        runnerWithConsole(Channel.MAIL)
            .withPropertyValues("app.security.console-fallbacks.allow-mail=true")
            .run { context -> assertThat(context).hasNotFailed() }
    }

    /** MailService belongs to the notification module; the core guard does not judge it. */
    @Test
    fun `the core guard leaves the mail service to the notification module`() {
        ApplicationContextRunner()
            .withInitializer { it.environment.setActiveProfiles("prod") }
            .withUserConfiguration(ProductionSafetyConfig::class.java)
            .withPropertyValues(
                "app.security.jwt.issuer=https://auth.example.test",
                "app.security.jwt.audience=example-api"
            )
            .withBean(SmsService::class.java, { RealSmsService() })
            .withBean(EmailService::class.java, { RealEmailService() })
            .withBean(MailService::class.java, { ConsoleMailService() })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean("notificationProductionSafetyCheck")
            }
    }

    @Test
    fun `the notification check stays off outside production profiles`() {
        ApplicationContextRunner()
            .withUserConfiguration(NotificationProductionSafetyConfiguration::class.java)
            .withBean(MailService::class.java, { ConsoleMailService() })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean("notificationProductionSafetyCheck")
            }
    }

    @Test
    fun `every console fallback can be waived at once with the legacy switch`() {
        runnerWithConsole(Channel.SMS, Channel.EMAIL, Channel.MAIL)
            .withPropertyValues("app.security.allow-console-fallbacks=true")
            .run { context -> assertThat(context).hasNotFailed() }
    }

    /**
     * The reason the per-channel switches exist: an application with no SMS provider used to have
     * to set the blanket waiver, which disarmed the mail guards along with the SMS one.
     */
    @Test
    fun `waiving SMS leaves the mail guards armed`() {
        runnerWithConsole(Channel.SMS, Channel.MAIL)
            .withPropertyValues("app.security.console-fallbacks.allow-sms=true")
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .hasStackTraceContaining("MailService is the console fallback")
                assertThat(stackTraceOf(context.startupFailure))
                    .doesNotContain("SmsService is the console fallback")
            }
    }

    @Test
    fun `email and mail are waived independently of each other`() {
        runnerWithConsole(Channel.EMAIL, Channel.MAIL)
            .withPropertyValues("app.security.console-fallbacks.allow-email=true")
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .hasStackTraceContaining("MailService is the console fallback")
                assertThat(stackTraceOf(context.startupFailure))
                    .doesNotContain("EmailService is the console fallback")
            }

        runnerWithConsole(Channel.EMAIL, Channel.MAIL)
            .withPropertyValues(
                "app.security.console-fallbacks.allow-email=true",
                "app.security.console-fallbacks.allow-mail=true"
            )
            .run { context -> assertThat(context).hasNotFailed() }
    }
}
