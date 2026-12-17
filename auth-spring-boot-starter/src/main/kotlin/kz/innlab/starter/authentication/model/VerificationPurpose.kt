package kz.innlab.starter.authentication.model

enum class VerificationPurpose {
    FORGOT_PASSWORD,
    CHANGE_EMAIL,
    CHANGE_PHONE,
    VERIFY_EMAIL,

    /** Passwordless email OTP login. */
    EMAIL_LOGIN,

    /** Phone OTP login. Previously lived in its own sms_verifications table. */
    PHONE_LOGIN,

    /** Re-authentication before an identity change, for accounts without a password. */
    REAUTH,

    /**
     * Telegram bot login. The identifier is the Telegram user id; length, lifetime, attempt limit
     * and dev code come from `app.auth.telegram.*`.
     */
    TELEGRAM_LOGIN
}
