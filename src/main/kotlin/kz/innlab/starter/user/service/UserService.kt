package kz.innlab.starter.user.service

import kz.innlab.starter.shared.security.FreshLoginGuard
import kz.innlab.starter.shared.error.ForbiddenOperationException
import kz.innlab.starter.shared.error.ResourceNotFoundException
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.RequiredAction
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.config.AuthTokenProperties
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class UserService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val authTokenProperties: AuthTokenProperties,
    private val refreshTokenRevoker: RefreshTokenRevoker,
    private val deviceRegistrationRevoker: DeviceRegistrationRevoker,
    private val freshLoginGuard: FreshLoginGuard,
    private val roleService: RoleService
) {

    /**
     * Admin-only user creation. Bypasses the registration.enabled gate.
     * Throws IllegalStateException (409) if email already exists.
     */
    @Transactional
    fun createUserByAdmin(
        email: String,
        rawPassword: String,
        name: String?,
        roles: Set<Role>?,
        temporary: Boolean = false
    ): User {
        // Called directly by consumers too, not only through AdminUserService.
        freshLoginGuard.requireFreshLogin()
        roleService.requireKnown(roles.orEmpty())
        if (userRepository.findByEmailIgnoreCase(email) != null) {
            throw IllegalStateException("Email already registered")
        }
        val user = User(email = email).apply {
            this.name = name
            this.passwordHash = passwordEncoder.encode(rawPassword)
            this.passwordTemporary = temporary
            linkProvider(AuthProvider.LOCAL)
            if (!roles.isNullOrEmpty()) {
                this.roles.clear()
                this.roles.addAll(roles)
            }
            if (temporary) {
                this.requiredActions.add(RequiredAction.UPDATE_PASSWORD)
            }
        }
        return userRepository.save(user)
    }

    @Transactional
    fun findOrCreateGoogleUser(
        providerId: String,
        email: String,
        name: String?,
        picture: String?,
        linkByVerifiedEmail: Boolean = false
    ): User {
        val byGoogleSub = userRepository.findByGoogleProviderId(providerId)
        if (byGoogleSub != null) {
            return byGoogleSub
        }
        val byEmail = userRepository.findByEmailIgnoreCase(email)
        if (byEmail != null) {
            // [email] is Google-verified (the caller checks). An unverified local account may belong
            // to someone who registered the address without owning it; an admin account is worth
            // an explicit link. Neither is taken over by email alone.
            val linkable = linkByVerifiedEmail &&
                byEmail.emailVerified &&
                Role.ADMIN !in byEmail.roles &&
                byEmail.providerIds[AuthProvider.GOOGLE] == null
            if (!linkable) {
                throw IllegalStateException("Account already exists; sign in to link a provider")
            }
            byEmail.linkProvider(AuthProvider.GOOGLE, providerId)
            if (byEmail.picture == null) byEmail.picture = picture
            return userRepository.save(byEmail)
        }
        if (!authTokenProperties.registration.enabled) {
            throw IllegalStateException("Registration is currently disabled")
        }
        return userRepository.save(
            User(email = email).also {
                it.linkProvider(AuthProvider.GOOGLE, providerId)
                it.name = name
                it.picture = picture
            }
        )
    }

    /**
     * Links the Google account [providerId] to the signed-in user [userId]. [email] must be the
     * Google-verified address of that Google account (the caller checks) and must equal the user's
     * own email. Ownership of the address is then proven, so an unverified email becomes verified.
     */
    @Transactional
    fun linkGoogleAccount(userId: UUID, providerId: String, email: String): User {
        val user = userRepository.findById(userId).orElseThrow { ResourceNotFoundException("User not found") }
        if (user.email.isBlank() || !user.email.equals(email, ignoreCase = true)) {
            throw ForbiddenOperationException("The Google account's email does not match this account")
        }
        val holder = userRepository.findByGoogleProviderId(providerId)
        if (holder != null && holder.id != user.id) {
            throw IllegalStateException("This Google account is linked to another user")
        }
        val linked = user.providerIds[AuthProvider.GOOGLE]
        if (linked != null && linked != providerId) {
            throw IllegalStateException("Another Google account is already linked")
        }
        user.linkProvider(AuthProvider.GOOGLE, providerId)
        user.emailVerified = true
        user.requiredActions.remove(RequiredAction.VERIFY_EMAIL)
        return userRepository.save(user)
    }

    @Transactional
    fun findOrCreateAppleUser(
        providerId: String,
        email: String?,   // Nullable: absent on subsequent Apple logins — this is expected
        name: String?
    ): User {
        // Step 1: Try Apple sub lookup — covers returning users where email is absent
        val byAppleSub = userRepository.findByAppleProviderId(providerId)
        if (byAppleSub != null) {
            return byAppleSub  // Returning user — no changes needed
        }

        // Step 2: First sign-in — email MUST be present
        val resolvedEmail = email
            ?: throw BadCredentialsException(
                "Email not present in Apple identity token on first sign-in"
            )

        // A matching email alone does not prove ownership of an existing local account.
        if (userRepository.findByEmailIgnoreCase(resolvedEmail) != null) {
            throw IllegalStateException("Account already exists; sign in to link a provider")
        }

        // Step 4: Create new user
        if (!authTokenProperties.registration.enabled) {
            throw IllegalStateException("Registration is currently disabled")
        }
        return userRepository.save(
            User(email = resolvedEmail).also {
                it.linkProvider(AuthProvider.APPLE, providerId)
                it.name = name
            }
        )
    }

    /**
     * Find an existing phone user or create a new one (find-or-create pattern).
     * Phone users are looked up by phone field (unique column).
     * Email is set to empty string since the column is NOT NULL.
     */
    @Transactional
    fun findOrCreatePhoneUser(phoneE164: String): User {
        val existing = userRepository.findByPhone(phoneE164)
        if (existing != null) return existing

        if (!authTokenProperties.registration.enabled) {
            throw IllegalStateException("Registration is currently disabled")
        }
        return userRepository.save(
            User(email = "").also {
                it.linkProvider(AuthProvider.LOCAL)
                it.phone = phoneE164
            }
        )
    }

    /** Find or create a passwordless email user after ownership was proven by OTP. */
    @Transactional
    fun findOrCreateEmailOtpUser(email: String): User {
        val existing = userRepository.findByEmailIgnoreCase(email)
        if (existing != null) {
            if (!existing.emailVerified) {
                // Whoever registered this unverified account never proved they own the address,
                // and the code just proved someone else does. Drop everything the registrant could
                // have attached — password, sessions, phone, push devices — or they keep a way back
                // into the account the real owner is now using.
                existing.passwordHash = null
                existing.phone = null
                refreshTokenRevoker.revokeAllFor(existing)
                deviceRegistrationRevoker.revokeAllFor(existing.id)
            }
            existing.linkProvider(AuthProvider.LOCAL)
            existing.emailVerified = true
            existing.requiredActions.remove(RequiredAction.VERIFY_EMAIL)
            return userRepository.save(existing)
        }

        if (!authTokenProperties.registration.enabled) {
            throw IllegalStateException("Registration is currently disabled")
        }
        return userRepository.save(
            User(email = email).also {
                it.linkProvider(AuthProvider.LOCAL)
                it.emailVerified = true
            }
        )
    }

    /**
     * [phoneE164] is a number Telegram verified as the user's own (a shared contact whose user id
     * is the sender's). It is the phone equivalent of a verified email: a new Telegram account
     * whose number belongs to an existing user is linked to that user instead of registering a
     * second one.
     */
    @Transactional
    fun findOrCreateTelegramUser(telegramUserId: Long, telegramUsername: String?, phoneE164: String? = null): User {
        val existing = userRepository.findByTelegramUserId(telegramUserId)
        if (existing != null) {
            var changed = false
            if (telegramUsername != null && existing.telegramUsername != telegramUsername) {
                existing.telegramUsername = telegramUsername
                changed = true
            }
            if (phoneE164 != null && existing.phone == null) {
                // Two accounts cannot be merged here: the other one may carry its own data.
                if (userRepository.findByPhone(phoneE164) != null) {
                    throw IllegalStateException("Phone number is already used by another account")
                }
                existing.phone = phoneE164
                changed = true
            }
            return if (changed) userRepository.save(existing) else existing
        }

        if (phoneE164 != null) {
            val phoneUser = userRepository.findByPhone(phoneE164)
            if (phoneUser != null) {
                // The number's owner already signed in with another Telegram account. Replacing
                // that link would hand the account to whoever holds the number now.
                if (phoneUser.telegramUserId != null) {
                    throw IllegalStateException("Phone number is linked to another Telegram account")
                }
                phoneUser.linkProvider(AuthProvider.TELEGRAM, telegramUserId.toString())
                phoneUser.telegramUserId = telegramUserId
                phoneUser.telegramUsername = telegramUsername
                return userRepository.save(phoneUser)
            }
        }

        if (!authTokenProperties.registration.enabled) {
            throw IllegalStateException("Registration is currently disabled")
        }
        return userRepository.save(
            User(email = "").also {
                it.linkProvider(AuthProvider.TELEGRAM, telegramUserId.toString())
                it.telegramUserId = telegramUserId
                it.telegramUsername = telegramUsername
                it.phone = phoneE164
            }
        )
    }

    @Transactional(readOnly = true)
    fun telegramUserHasPhone(telegramUserId: Long): Boolean =
        !userRepository.findByTelegramUserId(telegramUserId)?.phone.isNullOrBlank()

    @Transactional(readOnly = true)
    fun findById(id: UUID): User =
        userRepository.findById(id).orElseThrow { ResourceNotFoundException("User not found") }
}
