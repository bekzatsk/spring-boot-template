package kz.innlab.starter.config

import kz.innlab.starter.authentication.service.ConsoleSmsService
import kz.innlab.starter.authentication.service.ConsoleTelegramBotService
import kz.innlab.starter.authentication.service.TelegramBotService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.authentication.service.ConsoleEmailService
import org.springframework.beans.factory.InitializingBean
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Conditional

/**
 * Fail-fast guard against silently degraded production deployments.
 *
 * Refuses to start under a production profile ([ProductionProfiles]: `prod` or `production` by default) when:
 * - any `app.auth.*.dev-code` fixed-OTP override is set (account-takeover backdoor),
 * - Telegram auth is enabled without a webhook secret (webhook would accept forged updates),
 * - the Telegram Gateway OTP channel is enabled without a token (every send would fail over),
 *   or with a delivery-report `callback-url` that is not `https://`,
 * - a console fallback bean is serving a channel the application actually uses (verification codes
 *   would go to the log instead of to users): `SmsService` and `EmailService` here; the notification
 *   module checks its own `MailService` in `NotificationProductionSafetyCheck`.
 *
 * The console-fallback checks are waived per channel through
 * [ConsoleFallbackProperties], because an application typically uses some channels and not others.
 * `app.security.allow-console-fallbacks=true` still waives all of them at once and is kept for
 * compatibility, but prefer the per-channel switches: a blanket waiver set to get past a missing
 * SMS provider also disarms the mail guards.
 *
 * Whether a channel is used is not derivable from configuration — the `change-phone` endpoints send
 * an OTP whether or not the phone provider is enabled, and any consumer can send mail directly —
 * so the waiver is a statement by the operator, not a guess by the starter.
 */
@Configuration
@Conditional(OnProductionProfileCondition::class)
@EnableConfigurationProperties(
    ConsoleFallbackProperties::class,
    LegacyConsoleFallbackProperties::class,
    JwtIdentityProperties::class,
    VerificationProperties::class,
    TelegramAuthProperties::class,
    TelegramGatewayProperties::class,
    AuthCookieProperties::class
)
class ProductionSafetyConfig {

    @Bean
    fun productionSafetyGuard(
        smsService: ObjectProvider<SmsService>,
        emailService: ObjectProvider<EmailService>,
        telegramBotService: ObjectProvider<TelegramBotService>,
        consoleFallbacks: ConsoleFallbackProperties,
        jwtIdentity: JwtIdentityProperties,
        legacyFallbacks: LegacyConsoleFallbackProperties,
        verification: VerificationProperties,
        telegram: TelegramAuthProperties,
        telegramGateway: TelegramGatewayProperties,
        cookie: AuthCookieProperties
    ): InitializingBean = InitializingBean {
        val problems = mutableListOf<String>()

        if (jwtIdentity.issuer == "template-app" || jwtIdentity.audience == "template-app") {
            problems += "app.security.jwt.issuer and audience must identify this production environment and API"
        }

        val devCodes = listOf(
            verification.sms.devCode,
            verification.verification.devCode,
            verification.emailOtp.devCode,
            telegram.devCode
        )
        if (devCodes.any { it.isNotBlank() }) {
            problems += "a fixed OTP override (app.auth.*.dev-code) is set — this is an account-takeover " +
                "backdoor and must never be enabled in production"
        }
        if (cookie.enabled && !cookie.secure) {
            problems += "app.auth.cookie.enabled=true with app.auth.cookie.secure=false — auth cookies " +
                "would also travel over plain HTTP, where anyone on the path can read them"
        }
        if (telegram.enabled && telegramBotService.ifAvailable is ConsoleTelegramBotService) {
            problems += "app.auth.telegram.enabled=true but no bot token is configured — Telegram " +
                "login codes would never reach users; set app.auth.telegram.bot-token"
        }
        if (telegram.enabled && telegram.webhookSecret.isBlank()) {
            problems += "app.auth.telegram.enabled=true but app.auth.telegram.webhook-secret is blank — " +
                "the webhook endpoint would accept forged updates from anyone"
        }
        if (telegramGateway.enabled && telegramGateway.token.isBlank()) {
            problems += "app.auth.telegram-gateway.enabled=true but app.auth.telegram-gateway.token is blank — " +
                "every Telegram Gateway send would fail and phone codes would silently go through the next channel"
        }
        if (telegramGateway.enabled && telegramGateway.callbackUrl.isNotBlank() &&
            !telegramGateway.callbackUrl.trim().startsWith("https://", ignoreCase = true)
        ) {
            problems += "app.auth.telegram-gateway.callback-url is not https:// — delivery reports, with phone " +
                "numbers, would travel in clear text"
        }
        if (!legacyFallbacks.allowConsoleFallbacks && !consoleFallbacks.allowSms && smsService.ifAvailable is ConsoleSmsService) {
            problems += "SmsService is the console fallback — OTP codes for phone login and " +
                "/users/me/change-phone would be logged instead of sent; configure a real provider " +
                "(e.g. app.twilio.enabled=true), or set app.security.console-fallbacks.allow-sms=true " +
                "if this application sends no SMS"
        }
        if (!legacyFallbacks.allowConsoleFallbacks && !consoleFallbacks.allowEmail && emailService.ifAvailable is ConsoleEmailService) {
            problems += "EmailService is the console fallback — verification codes for registration, " +
                "passwordless login, password reset and email change would be logged instead of sent; configure mail " +
                "(app.mail.enabled=true), or set app.security.console-fallbacks.allow-email=true if this " +
                "application sends no verification email"
        }
        check(problems.isEmpty()) {
            "Refusing to start under a production profile (${ProductionProfiles.PROPERTY}) due to unsafe configuration:\n" +
                problems.joinToString("\n") { " - $it" }
        }
    }
}
