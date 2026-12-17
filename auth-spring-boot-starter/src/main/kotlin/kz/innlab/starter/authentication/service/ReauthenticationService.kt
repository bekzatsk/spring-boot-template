package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.ReauthCodeResponse
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.config.RateLimitProperties
import kz.innlab.starter.shared.error.ForbiddenOperationException
import kz.innlab.starter.shared.ratelimit.RateLimitExceededException
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.repository.requireById
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.UUID

/**
 * The re-authentication policy: how a signed-in caller proves, once more, that the account is
 * theirs before a sensitive change — the current password, a REAUTH code, or a fresh login.
 */
@Service
class ReauthenticationService(
    private val userRepository: UserRepository,
    private val verificationCodeService: VerificationCodeService,
    private val codeDispatcher: CodeDispatcher,
    private val passwordEncoder: PasswordEncoder,
    private val rateLimiter: RateLimiter,
    private val rateLimitProperties: RateLimitProperties
) {

    /**
     * Sends a re-authentication code to the account's current email, or its phone if it has none.
     * Lets an account without a password prove ownership before changing its email or phone.
     */
    fun requestReauthCode(userId: UUID): ReauthCodeResponse {
        val user = userRepository.requireById(userId)
        val phone = user.phone
        val channel = when {
            user.email.isNotBlank() -> "EMAIL"
            !phone.isNullOrBlank() -> "PHONE"
            else -> throw IllegalStateException("Account has no email or phone to send a code to")
        }
        val (verificationId, code) = verificationCodeService.createCode(
            userId.toString(), VerificationPurpose.REAUTH, userId = userId
        )
        if (channel == "EMAIL") codeDispatcher.sendEmail(user.email, code, VerificationPurpose.REAUTH)
        else codeDispatcher.sendPhone(phone!!, code, verificationId)
        return ReauthCodeResponse(verificationId, channel)
    }

    /**
     * A stolen access token must not be enough to move the account to an address the thief
     * controls. The caller proves ownership with the current password or a re-authentication code.
     * An account with neither a password nor an address to send a code to (Telegram-only) can
     * only add one right after logging in.
     */
    fun requireReauthentication(user: User, proof: ReauthProof) {
        // An unverified address may belong to someone else, who has not signed in yet. Letting
        // the registrant attach a phone or swap the address first gives them a way back in after
        // the owner claims the account through email-code login.
        if (!user.emailVerified && user.email.isNotBlank()) {
            throw ForbiddenOperationException("Verify your email address before changing your email or phone")
        }
        val password = proof.currentPassword
        val verificationId = proof.reauthVerificationId
        val code = proof.reauthCode
        when {
            password != null -> checkCurrentPassword(user, password)
            verificationId != null && code != null -> verificationCodeService.verifyCode(
                verificationId, user.id.toString(), VerificationPurpose.REAUTH, code
            )
            user.passwordHash == null && user.email.isBlank() && user.phone.isNullOrBlank() -> {
                val authTime = proof.authTime
                if (authTime == null || authTime.isBefore(Instant.now().minusSeconds(FRESH_LOGIN_SECONDS))) {
                    throw ForbiddenOperationException("Log in again to add an email or phone")
                }
            }
            else -> throw ForbiddenOperationException(
                "Reauthentication required: send currentPassword, or a code from /users/me/reauth/request"
            )
        }
    }

    /**
     * Checks [currentPassword] against the account's password, attempt-limited per user. Change
     * password and re-authentication share the counter: both guess the same secret.
     */
    fun checkCurrentPassword(user: User, currentPassword: String) {
        val hash = user.passwordHash
        if (AuthProvider.LOCAL !in user.providers || hash == null) {
            throw IllegalStateException("No password credentials to change")
        }
        val rule = rateLimitProperties.changePassword
        val key = "change-password:${user.id}"
        if (rateLimitProperties.enabled && !rateLimiter.tryAcquire(key, rule.maxAttempts, rule.windowSeconds)) {
            throw RateLimitExceededException("Too many attempts. Try again later.", rule.windowSeconds)
        }
        if (!passwordEncoder.matches(currentPassword, hash)) {
            throw BadCredentialsException("Current password is incorrect")
        }
        rateLimiter.reset(key)
    }

    private companion object {
        const val FRESH_LOGIN_SECONDS = 300L
    }
}

/** What the caller offered as proof of account ownership; see [ReauthenticationService.requireReauthentication]. */
data class ReauthProof(
    val currentPassword: String? = null,
    val reauthVerificationId: UUID? = null,
    val reauthCode: String? = null,
    /** The access token's auth_time: when the caller last logged in. */
    val authTime: Instant? = null
)
