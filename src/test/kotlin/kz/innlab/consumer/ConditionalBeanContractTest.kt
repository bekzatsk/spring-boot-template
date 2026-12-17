package kz.innlab.consumer

import kz.innlab.starter.authentication.controller.AppleAuthController
import kz.innlab.starter.authentication.controller.EmailOtpController
import kz.innlab.starter.authentication.controller.GoogleAuthController
import kz.innlab.starter.authentication.controller.LocalAuthController
import kz.innlab.starter.authentication.controller.PhoneAuthController
import kz.innlab.starter.authentication.controller.TelegramAuthController
import kz.innlab.starter.authentication.controller.TelegramGatewayCallbackController
import kz.innlab.starter.authentication.cookie.AuthCookieWriter
import kz.innlab.starter.authentication.service.AppleOAuth2Service
import kz.innlab.starter.authentication.service.EmailOtpService
import kz.innlab.starter.authentication.service.GoogleOAuth2Service
import kz.innlab.starter.authentication.service.LocalAuthService
import kz.innlab.starter.authentication.service.PhoneOtpService
import kz.innlab.starter.authentication.service.TelegramAuthService
import kz.innlab.starter.authentication.service.TelegramGatewayReportService
import kz.innlab.starter.authentication.service.TelegramGatewayService
import kz.innlab.starter.config.AuthorizationRulesCustomizer
import kz.innlab.starter.notification.security.NotificationAuthorizationRules
import kz.innlab.starter.notification.security.NotificationProductionSafetyCheck
import kz.innlab.starter.notification.service.FirebasePushService
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import java.security.KeyPair
import java.security.KeyPairGenerator
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * Covers the beans that are conditional on a property.
 *
 * [AutoConfigurationContractTest] proves the context starts and holds the unconditional beans; it
 * cannot prove anything about these. A conditional bean that is never declared does not break
 * startup — `AuthCookieWriter` is injected as `ObjectProvider<AuthCookieWriter>` by
 * `AuthResponseCookieAdvice` and `AuthController`, and absence means "cookie mode off" — so the
 * context comes up green with the feature silently dead. That is exactly what shipped in 0.1.0.
 *
 * Each case is asserted in both directions: present when the flag is on, absent when it is off.
 */
class ConditionalBeanContractTest {

    @Test
    fun `cookie writer is present when cookie mode is enabled`() {
        consumerContextRunner("app.auth.cookie.enabled=true")
            .run { assertThat(it).hasSingleBean(AuthCookieWriter::class.java) }
    }

    @Test
    fun `cookie writer is absent when cookie mode is disabled`() {
        consumerContextRunner("app.auth.cookie.enabled=false")
            .run { assertThat(it).doesNotHaveBean(AuthCookieWriter::class.java) }
    }

    @Test
    fun `cookie writer is absent when cookie mode is not configured at all`() {
        consumerContextRunner().run { assertThat(it).doesNotHaveBean(AuthCookieWriter::class.java) }
    }

    @Test
    fun `google provider beans follow the google flag`() {
        consumerContextRunner("app.auth.google.enabled=true", "app.auth.google.client-id=test")
            .run {
                assertThat(it).hasSingleBean(GoogleOAuth2Service::class.java)
                assertThat(it).hasSingleBean(GoogleAuthController::class.java)
            }
        consumerContextRunner("app.auth.google.enabled=false").run {
            assertThat(it).doesNotHaveBean(GoogleOAuth2Service::class.java)
            assertThat(it).doesNotHaveBean(GoogleAuthController::class.java)
        }
    }

    @Test
    fun `apple provider beans follow the apple flag`() {
        consumerContextRunner("app.auth.apple.enabled=true", "app.auth.apple.bundle-id=test")
            .run {
                assertThat(it).hasSingleBean(AppleOAuth2Service::class.java)
                assertThat(it).hasSingleBean(AppleAuthController::class.java)
            }
        consumerContextRunner("app.auth.apple.enabled=false").run {
            assertThat(it).doesNotHaveBean(AppleOAuth2Service::class.java)
            assertThat(it).doesNotHaveBean(AppleAuthController::class.java)
        }
    }

    @Test
    fun `telegram provider beans follow the telegram flag`() {
        consumerContextRunner("app.auth.telegram.enabled=true")
            .run {
                assertThat(it).hasSingleBean(TelegramAuthService::class.java)
                assertThat(it).hasSingleBean(TelegramAuthController::class.java)
            }
        consumerContextRunner("app.auth.telegram.enabled=false").run {
            assertThat(it).doesNotHaveBean(TelegramAuthService::class.java)
            assertThat(it).doesNotHaveBean(TelegramAuthController::class.java)
        }
    }

    @Test
    fun `local provider beans are on by default and can be switched off`() {
        consumerContextRunner().run {
            assertThat(it).hasSingleBean(LocalAuthService::class.java)
            assertThat(it).hasSingleBean(LocalAuthController::class.java)
        }
        consumerContextRunner("app.auth.local.enabled=false").run {
            assertThat(it).doesNotHaveBean(LocalAuthService::class.java)
            assertThat(it).doesNotHaveBean(LocalAuthController::class.java)
        }
    }

    @Test
    fun `phone provider beans are on by default and can be switched off`() {
        consumerContextRunner().run {
            assertThat(it).hasSingleBean(PhoneOtpService::class.java)
            assertThat(it).hasSingleBean(PhoneAuthController::class.java)
        }
        consumerContextRunner("app.auth.phone.enabled=false").run {
            assertThat(it).doesNotHaveBean(PhoneOtpService::class.java)
            assertThat(it).doesNotHaveBean(PhoneAuthController::class.java)
        }
    }

    @Test
    fun `email OTP provider beans are on by default and can be switched off`() {
        consumerContextRunner().run {
            assertThat(it).hasSingleBean(EmailOtpService::class.java)
            assertThat(it).hasSingleBean(EmailOtpController::class.java)
        }
        consumerContextRunner("app.auth.email-otp.enabled=false").run {
            assertThat(it).doesNotHaveBean(EmailOtpService::class.java)
            assertThat(it).doesNotHaveBean(EmailOtpController::class.java)
        }
    }

    @Test
    fun `OTP code lengths reject unsupported values`() {
        consumerContextRunner("app.auth.phone.code-length=5").run {
            assertThat(it).hasFailed()
            assertThat(it.startupFailure).hasStackTraceContaining("code-length must be 4 or 6")
        }
        consumerContextRunner("app.auth.email-otp.code-length=8").run {
            assertThat(it).hasFailed()
            assertThat(it.startupFailure).hasStackTraceContaining("code-length must be 4 or 6")
        }
    }

    @Test
    fun `firebase push service follows the firebase flag`() {
        consumerContextRunner("app.firebase.enabled=true")
            .withStubFirebaseApp()
            .run { assertThat(it).hasSingleBean(FirebasePushService::class.java) }

        consumerContextRunner("app.firebase.enabled=false")
            .run { assertThat(it).doesNotHaveBean(FirebasePushService::class.java) }
    }

    /**
     * OtpDeliveryService collects channels as a List<OtpDeliveryChannel>: a missing gateway bean is
     * an empty list, not a failure — and "telegram" in delivery-order is then silently skipped.
     */
    @Test
    fun `telegram gateway channel follows the telegram-gateway flag`() {
        consumerContextRunner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token"
        ).run { assertThat(it).hasSingleBean(TelegramGatewayService::class.java) }

        consumerContextRunner("app.auth.telegram-gateway.enabled=false")
            .run { assertThat(it).doesNotHaveBean(TelegramGatewayService::class.java) }

        consumerContextRunner()
            .run { assertThat(it).doesNotHaveBean(TelegramGatewayService::class.java) }
    }

    /** Without them delivery reports get a 404 and the Gateway retries, then drops them — silently. */
    @Test
    fun `telegram gateway delivery-report beans follow the telegram-gateway flag`() {
        consumerContextRunner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token"
        ).run {
            assertThat(it).hasSingleBean(TelegramGatewayReportService::class.java)
            assertThat(it).hasSingleBean(TelegramGatewayCallbackController::class.java)
        }

        consumerContextRunner().run {
            assertThat(it).doesNotHaveBean(TelegramGatewayReportService::class.java)
            assertThat(it).doesNotHaveBean(TelegramGatewayCallbackController::class.java)
        }
    }

    @Test
    fun `fallback on undelivered needs a ttl below the code lifetime`() {
        // Default ttl equals the 5-minute phone code lifetime: the report would come too late.
        consumerContextRunner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token",
            "app.auth.telegram-gateway.fallback-on-undelivered=true"
        ).run {
            assertThat(it).hasFailed()
            assertThat(it.startupFailure).hasStackTraceContaining("fallback-on-undelivered")
        }

        consumerContextRunner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token",
            "app.auth.telegram-gateway.fallback-on-undelivered=true",
            "app.auth.telegram-gateway.ttl-seconds=120"
        ).run { assertThat(it).hasNotFailed() }
    }

    @Test
    fun `telegram gateway ttl outside the code lifetime fails startup`() {
        consumerContextRunner("app.auth.telegram-gateway.ttl-seconds=10").run { assertThat(it).hasFailed() }
        consumerContextRunner("app.auth.telegram-gateway.ttl-seconds=900").run { assertThat(it).hasFailed() }
    }

    /**
     * SecurityConfig collects rules as ObjectProvider<AuthorizationRulesCustomizer>: without the
     * notification bean the chain still starts, and the admin-only mail and broadcast paths fall
     * through to public-paths.
     */
    @Test
    fun `notification authorization rules come with the notification module`() {
        consumerContextRunner().run {
            assertThat(it).hasSingleBean(NotificationAuthorizationRules::class.java)
            assertThat(it.getBeanNamesForType(AuthorizationRulesCustomizer::class.java))
                .containsExactly("notificationAuthorizationRules")
        }
        coreOnlyContextRunner().run {
            assertThat(it).hasNotFailed()
            assertThat(it).doesNotHaveBean(AuthorizationRulesCustomizer::class.java)
        }
    }

    /**
     * A production context, named `live` so application-prod.yaml stays out, with every guard of
     * the core satisfied. The signing key is supplied as a bean instead of a keystore.
     */
    private fun WebApplicationContextRunner.inProduction(vararg properties: String) =
        withPropertyValues(
            "spring.profiles.active=live",
            "app.security.production-profiles=live",
            "app.security.jwt.issuer=https://auth.example.test",
            "app.security.jwt.audience=example-api",
            "app.auth.telegram.enabled=false",
            *properties
        ).withBean(KeyPair::class.java, { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() })

    @Test
    fun `notification production check follows the production profile`() {
        consumerContextRunner().inProduction("app.security.allow-console-fallbacks=true").run {
            assertThat(it).hasNotFailed()
            assertThat(it.getBeanNamesForType(NotificationProductionSafetyCheck::class.java))
                .containsExactly("notificationProductionSafetyCheck")
        }
        consumerContextRunner().run {
            assertThat(it).doesNotHaveBean(NotificationProductionSafetyCheck::class.java)
        }
    }

    @Test
    fun `console mail fails a production start only where the notification module is present`() {
        val waivers = arrayOf(
            "app.security.console-fallbacks.allow-sms=true",
            "app.security.console-fallbacks.allow-email=true"
        )
        consumerContextRunner().inProduction(*waivers).run {
            assertThat(it).hasFailed()
            assertThat(it.startupFailure).hasStackTraceContaining("MailService is the console fallback")
        }
        coreOnlyContextRunner().inProduction(*waivers).run {
            assertThat(it).hasNotFailed()
            assertThat(it).hasBean("productionSafetyGuard")
            assertThat(it).doesNotHaveBean(NotificationProductionSafetyCheck::class.java)
        }
    }
}
