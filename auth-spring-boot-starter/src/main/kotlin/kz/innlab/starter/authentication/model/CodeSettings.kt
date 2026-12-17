package kz.innlab.starter.authentication.model

/**
 * Which group of settings gives a purpose's code length, dev override and — for [TELEGRAM] —
 * lifetime and attempt limit. Resolved into numbers by `PurposePolicies`.
 */
enum class CodeSettings {
    /** `app.auth.verification.dev-code`; six digits. */
    VERIFICATION,

    /** `app.auth.phone.code-length`, `app.auth.sms.dev-code`. */
    PHONE_OTP,

    /** `app.auth.email-otp.*`. */
    EMAIL_OTP,

    /** `app.auth.telegram.*`, including the lifetime (session TTL) and the attempt limit. */
    TELEGRAM
}
