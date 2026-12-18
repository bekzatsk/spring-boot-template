package kz.innlab.starter.shared.password

/**
 * A new password does not meet the [PasswordPolicy]. Answered with HTTP 400 and this message, so
 * the message must be fit for the client: say what is wrong, never echo the password.
 */
class PasswordPolicyViolationException(message: String) : RuntimeException(message)
