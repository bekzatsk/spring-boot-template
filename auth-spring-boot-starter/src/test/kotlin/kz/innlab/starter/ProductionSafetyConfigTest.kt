package kz.innlab.starter

import kz.innlab.starter.authentication.service.TelegramBotService
import kz.innlab.starter.authentication.service.ConsoleTelegramBotService
import kz.innlab.starter.authentication.service.ConsoleSmsService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.config.ProductionSafetyConfig
import kz.innlab.starter.config.VerificationProperties
import kz.innlab.starter.authentication.service.ConsoleEmailService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/**
 * The guard is the last line of defence against a production deployment that silently
 * degrades: a fixed OTP override, an unauthenticated Telegram webhook, or console
 * fallbacks writing verification codes to the log instead of sending them. The mail check of the
 * notification module is covered by `NotificationProductionSafetyTest` there.
 */
class ProductionSafetyConfigTest {

    /** Real provider stand-ins: not the Console* classes the guard rejects. */
    private class RealSmsService : SmsService {
        override fun sendCode(phone: String, code: String) = Unit
    }

    private class RealEmailService : EmailService {
        override fun sendCode(to: String, code: String, purpose: String) = Unit
    }

    private fun runner(vararg properties: String) = runnerFor("prod", *properties)

    private fun runnerFor(profile: String, vararg properties: String) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles(profile) }
        .withUserConfiguration(ProductionSafetyConfig::class.java)
        .withBean(SmsService::class.java, { RealSmsService() })
        .withBean(EmailService::class.java, { RealEmailService() })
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

    /**
     * The features get their settings from the properties beans, so the guard must judge those
     * beans, not a second reading of the environment.
     */
    @Test
    fun `judges the settings the features receive, not the raw environment`() {
        runner()
            .withBean(BeanPostProcessor::class.java, {
                object : BeanPostProcessor {
                    override fun postProcessAfterInitialization(bean: Any, beanName: String): Any =
                        if (bean is VerificationProperties) {
                            bean.copy(sms = VerificationProperties.Channel(devCode = "123456"))
                        } else {
                            bean
                        }
                }
            })
            .withUserConfiguration(VerificationBinding::class.java)
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure).hasStackTraceContaining("fixed OTP override")
            }
    }

    /** Binds the properties bean the way the starter does, whether or not the guard asks for it. */
    @EnableConfigurationProperties(VerificationProperties::class)
    private class VerificationBinding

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
        .withUserConfiguration(ProductionSafetyConfig::class.java)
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

    private enum class Channel { SMS, EMAIL }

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
    fun `an application that sends no SMS starts on the console fallback once SMS is waived`() {
        runnerWithConsole(Channel.SMS)
            .withPropertyValues("app.security.console-fallbacks.allow-sms=true")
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
