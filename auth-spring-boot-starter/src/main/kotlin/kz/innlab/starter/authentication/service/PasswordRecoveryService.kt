package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.shared.password.PasswordPolicy
import kz.innlab.starter.user.event.UserPasswordChangedEvent
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.RefreshTokenRevoker
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Account recovery without signing in: password reset and email verification.
 *
 * These endpoints are public, so they must not tell whether an address has an account: a request
 * for an unknown address gets the same answer, the same cooldown and roughly the same response
 * time as one for a real account (a decoy verificationId), and the code goes out in the background.
 */
@Service
class PasswordRecoveryService(
    private val userRepository: UserRepository,
    private val verificationCodeService: VerificationCodeService,
    private val codeDispatcher: CodeDispatcher,
    private val passwordEncoder: PasswordEncoder,
    // The port, not the repository: a consumer's revoker (one that also blocks access tokens,
    // say) must run on a password reset too.
    private val refreshTokenRevoker: RefreshTokenRevoker,
    private val rateLimiter: RateLimiter,
    private val domainEvents: DomainEvents,
    private val passwordPolicy: PasswordPolicy
) {

    /**
     * Request password reset (unauthenticated).
     *
     * Answers the same way whether or not the address has a password account: a verificationId
     * (a random one when there is nothing to reset), the same cooldown, and roughly the same time.
     * The code is sent off the request thread, so mail latency does not tell the two apart either.
     */
    fun requestPasswordReset(email: String): UUID {
        enforceCodeRequestCooldown(email, VerificationPurpose.FORGOT_PASSWORD)
        val user = userRepository.findByEmailIgnoreCase(email)

        // Social-only users have no password to reset
        if (user == null || AuthProvider.LOCAL !in user.providers || user.passwordHash == null) {
            return decoyVerificationId(VerificationPurpose.FORGOT_PASSWORD)
        }

        val (verificationId, code) = verificationCodeService.createCode(email, VerificationPurpose.FORGOT_PASSWORD)
        codeDispatcher.sendEmail(email, code, VerificationPurpose.FORGOT_PASSWORD, CodeDispatcher.Mode.BACKGROUND)
        return verificationId
    }

    /**
     * Reset password using verification code (unauthenticated).
     * Revokes all refresh tokens after reset (security: password was compromised).
     */
    @Transactional
    fun resetPassword(verificationId: UUID, email: String, code: String, newPassword: String) {
        // First: a refused password neither spends a verify attempt nor consumes the code.
        passwordPolicy.check(newPassword)
        verificationCodeService.verifyCode(verificationId, email, VerificationPurpose.FORGOT_PASSWORD, code)

        val user = userRepository.findByEmailIgnoreCase(email)
            ?: throw BadCredentialsException("Invalid verification code")

        // A new permanent password ends every session: the old one may have been compromised.
        user.changePassword(passwordEncoder.encode(newPassword)!!)
        userRepository.save(user)
        refreshTokenRevoker.revokeAllFor(user)
        domainEvents.raise(UserPasswordChangedEvent(user.id))
    }

    /**
     * Verify email ownership with a code (unauthenticated).
     * Clears the VERIFY_EMAIL required action so the user gains full access on next token issuance.
     *
     * Not idempotent on purpose: answering 200 for an already-verified address without checking
     * the code told anyone which addresses have verified accounts. A repeat call fails like a
     * wrong code, because the code is spent.
     */
    @Transactional
    fun verifyEmail(email: String, verificationId: UUID, code: String) {
        verificationCodeService.verifyCode(verificationId, email, VerificationPurpose.VERIFY_EMAIL, code)

        val user = userRepository.findByEmailIgnoreCase(email)
            ?: throw BadCredentialsException("Invalid verification code")

        user.markEmailVerified()
        userRepository.save(user)
    }

    /**
     * Resend the email-verification code (unauthenticated).
     * Answers alike for unknown, verified and unverified addresses; see [requestPasswordReset].
     */
    fun resendEmailVerification(email: String): UUID {
        enforceCodeRequestCooldown(email, VerificationPurpose.VERIFY_EMAIL)
        val user = userRepository.findByEmailIgnoreCase(email)
        if (user == null || user.emailVerified) return decoyVerificationId(VerificationPurpose.VERIFY_EMAIL)

        val (verificationId, code) = verificationCodeService.createCode(email, VerificationPurpose.VERIFY_EMAIL)
        codeDispatcher.sendEmail(email, code, VerificationPurpose.VERIFY_EMAIL, CodeDispatcher.Mode.BACKGROUND)
        return verificationId
    }

    /**
     * The once-a-minute cooldown, applied to every address. createCode enforces it only where a
     * code is actually issued, so a second request answered 409 for real accounts and 202 for
     * unknown ones.
     */
    private fun enforceCodeRequestCooldown(email: String, purpose: VerificationPurpose) {
        if (!rateLimiter.tryAcquire("code-request:$purpose:${email.lowercase()}", 1, CODE_REQUEST_COOLDOWN_SECONDS)) {
            throw IllegalStateException("Please wait before requesting a new code")
        }
    }

    /**
     * Stands in for a real verificationId. Counts against the send limits and hashes a throwaway
     * code as createCode would, so neither the limits nor the response time give it away;
     * redeeming the id fails like a wrong code.
     */
    private fun decoyVerificationId(purpose: VerificationPurpose): UUID {
        verificationCodeService.checkSendAllowed(purpose)
        passwordEncoder.encode(UUID.randomUUID().toString())
        return UUID.randomUUID()
    }

    private companion object {
        const val CODE_REQUEST_COOLDOWN_SECONDS = 60L
    }
}
