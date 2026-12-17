package kz.innlab.starter.authentication.model

/**
 * What a one-time code is for. Every trait of a purpose is declared on its entry, so a new purpose
 * is added here and nowhere else; `VerificationPurposeTraitsIntegrationTest` fails until its expected traits are listed.
 *
 * @property identifierKind what the identifier is, and so how it is normalized.
 * @property shortLived the code is read off a screen and typed in at once: 5 minutes instead of 15
 *   (a [CodeSettings.TELEGRAM] code lives as long as its login session instead).
 * @property codeSettings which settings give the code length, dev override and limits.
 * @property phoneSource where the record keeps the number the code went to, if it went to one.
 */
enum class VerificationPurpose(
    val identifierKind: IdentifierKind,
    val shortLived: Boolean,
    val codeSettings: CodeSettings,
    val phoneSource: PhoneSource = PhoneSource.NONE
) {
    FORGOT_PASSWORD(IdentifierKind.EMAIL, shortLived = false, CodeSettings.VERIFICATION),

    /** Keyed by the account id; the new address is the record's `newValue`. */
    CHANGE_EMAIL(IdentifierKind.USER_ID, shortLived = false, CodeSettings.VERIFICATION),

    /** Keyed by the account id; the new number is the record's `newValue`, and the code goes there. */
    CHANGE_PHONE(IdentifierKind.USER_ID, shortLived = false, CodeSettings.VERIFICATION, PhoneSource.NEW_VALUE),

    VERIFY_EMAIL(IdentifierKind.EMAIL, shortLived = false, CodeSettings.VERIFICATION),

    /** Passwordless email OTP login. */
    EMAIL_LOGIN(IdentifierKind.EMAIL, shortLived = true, CodeSettings.EMAIL_OTP),

    /** Phone OTP login. Previously lived in its own sms_verifications table. */
    PHONE_LOGIN(IdentifierKind.PHONE, shortLived = true, CodeSettings.PHONE_OTP, PhoneSource.IDENTIFIER),

    /** Re-authentication before an identity change, for accounts without a password. */
    REAUTH(IdentifierKind.USER_ID, shortLived = false, CodeSettings.VERIFICATION),

    /**
     * Telegram bot login. The identifier is the Telegram user id; length, lifetime, attempt limit
     * and dev code come from `app.auth.telegram.*`.
     */
    TELEGRAM_LOGIN(IdentifierKind.USER_ID, shortLived = true, CodeSettings.TELEGRAM);

    /** Where a record of the purpose keeps the phone number its code was sent to. */
    enum class PhoneSource {
        /** The code does not go to a phone number. */
        NONE,

        /** The identifier is the number. */
        IDENTIFIER,

        /** The record's `newValue` is the number. */
        NEW_VALUE
    }

    /** The code of this purpose is sent to a phone number, which [phoneFrom] reads. */
    val carriesPhone: Boolean get() = phoneSource != PhoneSource.NONE

    /** The number [record]'s code was sent to; null when the purpose sends to no number. */
    fun phoneFrom(record: VerificationCode): String? = when (phoneSource) {
        PhoneSource.NONE -> null
        PhoneSource.IDENTIFIER -> record.identifier
        PhoneSource.NEW_VALUE -> record.newValue
    }
}
