package kz.innlab.starter.user.service

import kz.innlab.starter.config.AuthTokenProperties
import kz.innlab.starter.user.model.AuthProvider

/**
 * Decides whether a new account may be created. Every self sign-up path (email + password, Google,
 * Apple, phone OTP, email OTP, Telegram) asks it before creating a user; admin-created accounts do
 * not.
 *
 * The default follows `app.auth.registration.enabled`. Declare a bean of this type for invite-only
 * sign-up, an email-domain allow-list or a per-provider rule. Throw [IllegalStateException] to
 * refuse: it answers 409 like the built-in "Registration is currently disabled".
 */
fun interface RegistrationPolicy {

    /** [email] is null or blank for phone and Telegram sign-ups. */
    fun requireOpen(provider: AuthProvider, email: String?)
}

/** The `app.auth.registration.enabled` switch. */
class PropertyRegistrationPolicy(
    private val authTokenProperties: AuthTokenProperties
) : RegistrationPolicy {

    override fun requireOpen(provider: AuthProvider, email: String?) {
        if (!authTokenProperties.registration.enabled) {
            throw IllegalStateException("Registration is currently disabled")
        }
    }
}
