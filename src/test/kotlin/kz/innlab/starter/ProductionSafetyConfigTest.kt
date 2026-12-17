package kz.innlab.starter

import kz.innlab.starter.authentication.service.TelegramBotService
import kz.innlab.starter.authentication.service.ConsoleTelegramBotService
import kz.innlab.starter.authentication.service.ConsoleSmsService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.notification.autoconfigure.NotificationProductionSafetyConfiguration
import kz.innlab.starter.config.ProductionSafetyConfig
import kz.innlab.starter.authentication.service.ConsoleEmailService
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
 * The guard is the last line of defence against a production deployment that silently
 * degrades: a fixed OTP override, an unauthenticated Telegram webhook, or console
 * fallbacks writing verification codes to the log instead of sending them.
 */
class ProductionSafetyConfigTest {

    /** Real provider stand-ins: not the Console* classes the guard rejects. */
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

    private fun runner(vararg properties: String) = runnerFor("prod", *properties)

    private fun runnerFor(profile: String, vararg properties: String) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles(profile) }
        .withUserConfiguration(ProductionSafetyConfig::class.java)
        .withBean(SmsService::class.java, { RealSmsService() })
        .withBean(EmailService::class.java, { RealEmailService() })
        .withBean(MailService::class.java, { RealMailService() })
        .withPropertyValues(
            "app.security.jwt.issuer=https://auth.example.test",
            "app.security.jwt.audience=example-api",
            *properties
        )

    @Test
    fun `starts when real providers are configured and no dev override is set`() {
        runner().run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).hasBean("productionSafetyGuard")
        }
    }

    @Test
    fun `guards the production profile, not only prod`() {
        runnerFor("production", "app.auth.sms.dev-code=123456").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("fixed OTP override")
        }
    }

    @Test
    fun `guards a profile named in app security production-profiles`() {
        runnerFor(
            "live",
            "app.security.production-profiles=live",
            "app.auth.sms.dev-code=123456"
        ).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("fixed OTP override")
        }
    }

    @Test
    fun `stays off outside production profiles`() {
        runnerFor("staging", "app.auth.sms.dev-code=123456").run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).doesNotHaveBean("productionSafetyGuard")
        }
    }

    @Test
    fun `refuses default JWT issuer in production`() {
        runner("app.security.jwt.issuer=template-app").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("issuer and audience")
        }
    }

    @Test
    fun `refuses to start when an SMS dev-code override is set`() {
        runner("app.auth.sms.dev-code=123456").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("dev-code")
        }
    }

    @Test
    fun `refuses to start when a verification dev-code override is set`() {
        runner("app.auth.verification.dev-code=123456").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("dev-code")
        }
    }

    @Test
    fun `refuses to start with auth cookies that are not Secure`() {
        runner("app.auth.cookie.enabled=true", "app.auth.cookie.secure=false").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("cookie.secure")
        }
    }

    @Test
    fun `refuses to start when Telegram is enabled without a webhook secret`() {
        runner("app.auth.telegram.enabled=true").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("webhook-secret")
        }
    }

    @Test
    fun `starts when Telegram is enabled with a webhook secret`() {
        runner(
            "app.auth.telegram.enabled=true",
            "app.auth.telegram.webhook-secret=s3cret"
        ).run { context ->
            assertThat(context).hasNotFailed()
        }
    }

    @Test
    fun `refuses to start when Telegram is enabled without a bot token`() {
        runner(
            "app.auth.telegram.enabled=true",
            "app.auth.telegram.webhook-secret=s3cret"
        )
            .withBean(TelegramBotService::class.java, { ConsoleTelegramBotService() })
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).hasStackTraceContaining("bot-token")
            }
    }

    @Test
    fun `refuses to start when the Telegram Gateway is enabled without a token`() {
        runner("app.auth.telegram-gateway.enabled=true").run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("app.auth.telegram-gateway.token")
        }
    }

    @Test
    fun `starts when the Telegram Gateway is enabled with a token`() {
        runner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token"
        ).run { context -> assertThat(context).hasNotFailed() }
    }

    @Test
    fun `refuses to start when the Telegram Gateway callback-url is not https`() {
        runner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token",
            "app.auth.telegram-gateway.callback-url=http://api.example.test/api/v1/auth/telegram-gateway/callback"
        ).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("app.auth.telegram-gateway.callback-url")
        }
    }

    @Test
    fun `starts when the Telegram Gateway callback-url is https`() {
        runner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token",
            "app.auth.telegram-gateway.callback-url=https://api.example.test/api/v1/auth/telegram-gateway/callback"
        ).run { context -> assertThat(context).hasNotFailed() }
    }

    @Test
    fun `a Telegram Gateway token without the flag is not a problem`() {
        runner("app.auth.telegram-gateway.enabled=false").run { context -> assertThat(context).hasNotFailed() }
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
    fun `refuses to start when the console SMS fallback is serving traffic`() {
        runnerWithConsole(Channel.SMS).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("SmsService is the console fallback")
        }
    }

    @Test
    fun `refuses to start when the console email fallback is serving traffic`() {
        runnerWithConsole(Channel.EMAIL).run { context ->
            assertThat(context).hasFailed()
            assertThat(context.startupFailure).hasStackTraceContaining("EmailService is the console fallback")
        }
    }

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
    fun `the core guard starts without any MailService`() {
        ApplicationContextRunner()
            .withInitializer { it.environment.setActiveProfiles("prod") }
            .withUserConfiguration(ProductionSafetyConfig::class.java)
            .withPropertyValues(
                "app.security.jwt.issuer=https://auth.example.test",
                "app.security.jwt.audience=example-api"
            )
            .withBean(SmsService::class.java, { RealSmsService() })
            .withBean(EmailService::class.java, { RealEmailService() })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasBean("productionSafetyGuard")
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
    fun `an application that sends no SMS starts on the console fallback once SMS is waived`() {
        runnerWithConsole(Channel.SMS)
            .withPropertyValues("app.security.console-fallbacks.allow-sms=true")
            .run { context -> assertThat(context).hasNotFailed() }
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

    @Test
    fun `a waiver does not excuse a dev-code override`() {
        runnerWithConsole(Channel.SMS)
            .withPropertyValues(
                "app.security.console-fallbacks.allow-sms=true",
                "app.auth.sms.dev-code=123456"
            )
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).hasStackTraceContaining("dev-code")
            }
    }

    @Test
    fun `guard is inactive outside the prod profile`() {
        ApplicationContextRunner()
            .withUserConfiguration(ProductionSafetyConfig::class.java)
            .withPropertyValues("app.auth.sms.dev-code=123456")
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean("productionSafetyGuard")
            }
    }
}
