package kz.innlab.starter.shared.password

import kz.innlab.starter.config.PasswordProperties

/**
 * The default [PasswordPolicy]: between `app.auth.password.min-length` (10) and `max-length` (128)
 * characters. Deliberately without a stereotype annotation: the auto-configuration declares it.
 */
open class LengthPasswordPolicy(private val properties: PasswordProperties) : PasswordPolicy {

    override fun check(rawPassword: String) {
        if (rawPassword.length !in properties.minLength..properties.maxLength) {
            throw PasswordPolicyViolationException(
                "Password must be ${properties.minLength}-${properties.maxLength} characters"
            )
        }
    }
}
