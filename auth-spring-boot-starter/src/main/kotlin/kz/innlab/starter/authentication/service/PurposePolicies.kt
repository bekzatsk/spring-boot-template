package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.model.CodeSettings
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.config.VerificationProperties

/** Length, lifetime, attempt limit and dev override of the codes of one purpose. */
internal data class PurposePolicy(
    val codeLength: Int,
    val expirySeconds: Long,
    val maxAttempts: Int,
    /** Fixed code for local development; blank when unset. */
    val devCode: String
)

/**
 * Turns a purpose's [VerificationPurpose.codeSettings] and [VerificationPurpose.shortLived] into
 * numbers from the current properties. Reads them on every call: nothing is cached.
 */
internal class PurposePolicies(
    private val verificationProperties: VerificationProperties,
    private val telegramProperties: TelegramAuthProperties
) {

    companion object {
        const val DEFAULT_EXPIRY_SECONDS = 15 * 60L
        const val SHORT_EXPIRY_SECONDS = VerificationCodeService.PHONE_EXPIRY_MINUTES * 60
        const val DEFAULT_CODE_LENGTH = 6
        const val DEFAULT_MAX_ATTEMPTS = 3
    }

    fun of(purpose: VerificationPurpose): PurposePolicy {
        val expiry = if (purpose.shortLived) SHORT_EXPIRY_SECONDS else DEFAULT_EXPIRY_SECONDS
        // Exhaustive over the settings groups, not over purposes: a new purpose needs no line here.
        return when (purpose.codeSettings) {
            CodeSettings.VERIFICATION -> PurposePolicy(
                DEFAULT_CODE_LENGTH, expiry, DEFAULT_MAX_ATTEMPTS, verificationProperties.verification.devCode
            )
            // Phone OTP keeps its own dev override so app.auth.sms.dev-code stays meaningful.
            CodeSettings.PHONE_OTP -> PurposePolicy(
                verificationProperties.phone.codeLength, expiry, DEFAULT_MAX_ATTEMPTS, verificationProperties.sms.devCode
            )
            CodeSettings.EMAIL_OTP -> PurposePolicy(
                verificationProperties.emailOtp.codeLength, expiry, DEFAULT_MAX_ATTEMPTS, verificationProperties.emailOtp.devCode
            )
            // A Telegram code lives as long as the login session it belongs to.
            CodeSettings.TELEGRAM -> PurposePolicy(
                telegramProperties.codeLength, telegramProperties.sessionTtlSeconds,
                telegramProperties.maxAttempts, telegramProperties.devCode
            )
        }
    }
}
