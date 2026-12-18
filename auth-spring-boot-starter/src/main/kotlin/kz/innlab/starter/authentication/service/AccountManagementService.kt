package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.ReauthCodeResponse
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.shared.password.PasswordPolicy
import kz.innlab.starter.shared.util.normalizeToE164
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.event.UserContactChangedEvent
import kz.innlab.starter.user.event.UserPasswordChangedEvent
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.repository.requireById
import kz.innlab.starter.user.service.RefreshTokenRevoker
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Changes to a signed-in user's own identity: password, email and phone.
 *
 * Unauthenticated recovery moved to [PasswordRecoveryService] and the re-authentication policy to
 * [ReauthenticationService]; the methods kept here for them are deprecated delegates, removed in
 * the next minor release.
 */
@Service
class AccountManagementService(
    private val userRepository: UserRepository,
    private val verificationCodeService: VerificationCodeService,
    private val codeDispatcher: CodeDispatcher,
    private val passwordEncoder: PasswordEncoder,
    // The port, not the repository: a consumer's revoker (one that also blocks access tokens,
    // say) must run on password and identity changes too, the most sensitive flows of all.
    private val refreshTokenRevoker: RefreshTokenRevoker,
    private val domainEvents: DomainEvents,
    private val reauthenticationService: ReauthenticationService,
    private val passwordRecoveryService: PasswordRecoveryService,
    private val passwordPolicy: PasswordPolicy
) {

    @Deprecated(
        "Moved to PasswordRecoveryService; removed in the next minor release",
        ReplaceWith("passwordRecoveryService.requestPasswordReset(email)")
    )
    fun requestPasswordReset(email: String): UUID = passwordRecoveryService.requestPasswordReset(email)

    @Deprecated(
        "Moved to PasswordRecoveryService; removed in the next minor release",
        ReplaceWith("passwordRecoveryService.resetPassword(verificationId, email, code, newPassword)")
    )
    fun resetPassword(verificationId: UUID, email: String, code: String, newPassword: String) =
        passwordRecoveryService.resetPassword(verificationId, email, code, newPassword)

    @Deprecated(
        "Moved to PasswordRecoveryService; removed in the next minor release",
        ReplaceWith("passwordRecoveryService.verifyEmail(email, verificationId, code)")
    )
    fun verifyEmail(email: String, verificationId: UUID, code: String) =
        passwordRecoveryService.verifyEmail(email, verificationId, code)

    @Deprecated(
        "Moved to PasswordRecoveryService; removed in the next minor release",
        ReplaceWith("passwordRecoveryService.resendEmailVerification(email)")
    )
    fun resendEmailVerification(email: String): UUID = passwordRecoveryService.resendEmailVerification(email)

    @Deprecated(
        "Moved to ReauthenticationService; removed in the next minor release",
        ReplaceWith("reauthenticationService.requestReauthCode(userId)")
    )
    fun requestReauthCode(userId: UUID): ReauthCodeResponse = reauthenticationService.requestReauthCode(userId)

    /**
     * Change password (authenticated).
     * Verifies current password, updates to new password, revokes all refresh tokens.
     */
    @Transactional
    fun changePassword(userId: UUID, currentPassword: String, newPassword: String) {
        // First: a refused new password must not spend a current-password attempt.
        passwordPolicy.check(newPassword)
        val user = userRepository.requireById(userId)

        if (AuthProvider.LOCAL !in user.providers || user.passwordHash == null) {
            throw IllegalStateException("No password credentials to change")
        }

        reauthenticationService.checkCurrentPassword(user, currentPassword)

        applyNewPassword(user, newPassword)
    }

    /**
     * Request email change (authenticated).
     * Sends verification code to NEW email (proves ownership).
     * Uses userId as identifier for rate limiting (email changes during flow).
     */
    fun requestEmailChange(userId: UUID, newEmail: String, proof: ReauthProof): UUID {
        val user = userRepository.requireById(userId)
        reauthenticationService.requireReauthentication(user, proof)

        if (userRepository.findByEmailIgnoreCase(newEmail) != null) {
            throw IllegalStateException("Email already in use")
        }

        val (verificationId, code) = verificationCodeService.createCode(
            userId.toString(), VerificationPurpose.CHANGE_EMAIL, newValue = newEmail, userId = userId
        )
        codeDispatcher.sendEmail(newEmail, code, VerificationPurpose.CHANGE_EMAIL)
        return verificationId
    }

    /**
     * Verify email change (authenticated).
     * Re-checks uniqueness at verify step (race condition protection).
     */
    @Transactional
    fun verifyEmailChange(userId: UUID, verificationId: UUID, code: String) {
        val verified = verificationCodeService.verifyCode(
            verificationId, userId.toString(), VerificationPurpose.CHANGE_EMAIL, code
        )

        val newEmail = verified.newValue
            ?: throw IllegalStateException("Missing new email value")

        // Race condition protection: re-check uniqueness at verify time
        if (userRepository.findByEmailIgnoreCase(newEmail) != null) {
            throw IllegalStateException("Email already in use")
        }

        val user = userRepository.requireById(userId)
        user.email = newEmail
        // The code just went to the new address, so it is proven.
        user.markEmailVerified()
        userRepository.save(user)
        // Whoever else holds a session must log in again — with the new address now in charge.
        refreshTokenRevoker.revokeAllFor(user)
        domainEvents.raise(UserContactChangedEvent(user.id, UserContactChangedEvent.Channel.EMAIL))
    }

    /**
     * Request phone change (authenticated).
     * Normalizes to E.164, checks uniqueness, sends OTP via SMS.
     * Uses userId as identifier for rate limiting.
     */
    fun requestPhoneChange(userId: UUID, phone: String, proof: ReauthProof): UUID {
        val phoneE164 = normalizeToE164(phone)

        val user = userRepository.requireById(userId)
        reauthenticationService.requireReauthentication(user, proof)

        if (userRepository.findByPhone(phoneE164) != null) {
            throw IllegalStateException("Phone number already in use")
        }

        val (verificationId, code) = verificationCodeService.createCode(
            userId.toString(), VerificationPurpose.CHANGE_PHONE, newValue = phoneE164, userId = userId
        )
        codeDispatcher.sendPhone(phoneE164, code, verificationId)
        return verificationId
    }

    /**
     * Verify phone change (authenticated).
     * Re-checks uniqueness at verify step (race condition protection).
     * Ensures LOCAL provider is present.
     */
    @Transactional
    fun verifyPhoneChange(userId: UUID, verificationId: UUID, phone: String, code: String) {
        val phoneE164 = normalizeToE164(phone)

        val verified = verificationCodeService.verifyCode(
            verificationId, userId.toString(), VerificationPurpose.CHANGE_PHONE, code
        )
        val requestedPhone = verified.newValue
            ?: throw IllegalArgumentException("Phone verification request has no number")
        require(phoneE164 == requestedPhone) { "Phone does not match verification request" }

        // Race condition protection: re-check uniqueness at verify time
        if (userRepository.findByPhone(phoneE164) != null) {
            throw IllegalStateException("Phone number already in use")
        }

        val user = userRepository.requireById(userId)
        user.phone = requestedPhone
        user.linkProvider(AuthProvider.LOCAL) // Idempotent — ensures LOCAL provider is present
        userRepository.save(user)
        refreshTokenRevoker.revokeAllFor(user)
        domainEvents.raise(UserContactChangedEvent(user.id, UserContactChangedEvent.Channel.PHONE))
    }

    /** A new permanent password ends every session: the old one may have been compromised. */
    private fun applyNewPassword(user: User, newPassword: String) {
        user.changePassword(passwordEncoder.encode(newPassword)!!)
        userRepository.save(user)
        refreshTokenRevoker.revokeAllFor(user)
        domainEvents.raise(UserPasswordChangedEvent(user.id))
    }
}
