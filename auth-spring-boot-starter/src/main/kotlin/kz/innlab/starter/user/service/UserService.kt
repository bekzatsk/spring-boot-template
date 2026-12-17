package kz.innlab.starter.user.service

import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.repository.requireById
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Reading a user for the profile endpoint.
 *
 * Find-or-create of the sign-in providers and [register] moved to [UserProvisioningService], admin
 * user creation to [AdminUserService]; the methods kept here for them are deprecated delegates,
 * removed in the next minor release.
 */
@Service
class UserService(
    private val userRepository: UserRepository,
    private val userProvisioningService: UserProvisioningService,
    private val adminUserService: AdminUserService
) {

    @Transactional(readOnly = true)
    fun findById(id: UUID): User = userRepository.requireById(id)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.register(user, provider)")
    )
    fun register(user: User, provider: AuthProvider): User = userProvisioningService.register(user, provider)

    /**
     * Admin user creation without an audit record. Checks the caller's recent login like
     * [AdminUserService.createUser].
     */
    @Deprecated(
        "Use AdminUserService.createUser, which also writes the audit record; removed in the next minor release",
        ReplaceWith("adminUserService.createUser(adminId, email, rawPassword, name, roles, temporary)")
    )
    fun createUserByAdmin(
        email: String,
        rawPassword: String,
        name: String?,
        roles: Set<Role>?,
        temporary: Boolean = false
    ): User = adminUserService.createAccount(email, rawPassword, name, roles, temporary)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.findOrCreateGoogleUser(providerId, email, name, picture, linkByVerifiedEmail)")
    )
    fun findOrCreateGoogleUser(
        providerId: String,
        email: String,
        name: String?,
        picture: String?,
        linkByVerifiedEmail: Boolean = false
    ): User = userProvisioningService.findOrCreateGoogleUser(providerId, email, name, picture, linkByVerifiedEmail)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.linkGoogleAccount(userId, providerId, email)")
    )
    fun linkGoogleAccount(userId: UUID, providerId: String, email: String): User =
        userProvisioningService.linkGoogleAccount(userId, providerId, email)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.findOrCreateAppleUser(providerId, email, name)")
    )
    fun findOrCreateAppleUser(providerId: String, email: String?, name: String?): User =
        userProvisioningService.findOrCreateAppleUser(providerId, email, name)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.findOrCreatePhoneUser(phoneE164)")
    )
    fun findOrCreatePhoneUser(phoneE164: String): User = userProvisioningService.findOrCreatePhoneUser(phoneE164)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.findOrCreateEmailOtpUser(email)")
    )
    fun findOrCreateEmailOtpUser(email: String): User = userProvisioningService.findOrCreateEmailOtpUser(email)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.findOrCreateTelegramUser(telegramUserId, telegramUsername, phoneE164)")
    )
    fun findOrCreateTelegramUser(telegramUserId: Long, telegramUsername: String?, phoneE164: String? = null): User =
        userProvisioningService.findOrCreateTelegramUser(telegramUserId, telegramUsername, phoneE164)

    @Deprecated(
        "Moved to UserProvisioningService; removed in the next minor release",
        ReplaceWith("userProvisioningService.telegramUserHasPhone(telegramUserId)")
    )
    fun telegramUserHasPhone(telegramUserId: Long): Boolean =
        userProvisioningService.telegramUserHasPhone(telegramUserId)
}
