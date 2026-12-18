package kz.innlab.starter.user.service

import kz.innlab.starter.shared.password.PasswordPolicy
import kz.innlab.starter.shared.security.FreshLoginGuard
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.user.event.UserContactChangedEvent
import kz.innlab.starter.user.event.UserDeletedEvent
import kz.innlab.starter.user.event.UserRegisteredEvent
import kz.innlab.starter.user.event.UserPasswordChangedEvent
import kz.innlab.starter.user.event.UserRolesChangedEvent
import kz.innlab.starter.shared.util.normalizeToE164
import kz.innlab.starter.user.dto.UserSummaryResponse
import kz.innlab.starter.user.model.AdminAuditLog
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.AdminAuditLogRepository
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.repository.requireById
import org.slf4j.LoggerFactory
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class AdminUserService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val refreshTokenRevoker: RefreshTokenRevoker,
    private val auditLogRepository: AdminAuditLogRepository,
    private val freshLoginGuard: FreshLoginGuard,
    private val roleService: RoleService,
    private val domainEvents: DomainEvents,
    private val passwordPolicy: PasswordPolicy
) {

    companion object {
        private val log = LoggerFactory.getLogger(AdminUserService::class.java)
        private const val MAX_PAGE_SIZE = 100

        /** Sortable columns. Anything else — passwordHash included — is refused. */
        private val SORTABLE = setOf("email", "name", "phone", "createdAt")
    }

    @Transactional(readOnly = true)
    fun list(query: String?, pageable: Pageable): Page<UserSummaryResponse> {
        // Sorting by an arbitrary property let a caller order users by passwordHash, and Spring's
        // default ceiling of 2000 rows a page made the listing an easy way to dump the table.
        pageable.sort.forEach {
            require(it.property in SORTABLE) { "Cannot sort by '${it.property}'; allowed: $SORTABLE" }
        }
        val bounded = PageRequest.of(pageable.pageNumber, pageable.pageSize.coerceAtMost(MAX_PAGE_SIZE), pageable.sort)
        return userRepository.searchSummaries(escapeLikeWildcards(query), bounded)
    }

    /**
     * Admin user creation, audited like every other admin change. Bypasses [RegistrationPolicy];
     * an email already registered answers 409.
     */
    @Transactional
    fun createUser(
        adminId: UUID,
        email: String,
        rawPassword: String,
        name: String?,
        roles: Set<Role>?,
        temporary: Boolean
    ): User {
        val user = createAccount(email, rawPassword, name, roles, temporary)
        audit(adminId, "CREATE_USER", user.id, after = "roles=${user.roles.map { it.name }.sorted()}")
        return user
    }

    /**
     * The account an admin creates: bypasses [RegistrationPolicy], refuses unknown roles and an
     * email already registered (409). Not audited — [createUser] is the public way in; this stays
     * for the deprecated `UserService.createUserByAdmin`.
     */
    @Transactional
    internal fun createAccount(
        email: String,
        rawPassword: String,
        name: String?,
        roles: Set<Role>?,
        temporary: Boolean
    ): User {
        // Here, not in a controller: consumers call the service directly.
        freshLoginGuard.requireFreshLogin()
        passwordPolicy.check(rawPassword)
        roleService.requireKnown(roles.orEmpty())
        if (userRepository.findByEmailIgnoreCase(email) != null) {
            throw IllegalStateException("Email already registered")
        }
        val user = User(email = email).apply {
            this.name = name
            changePassword(passwordEncoder.encode(rawPassword)!!, temporary)
            linkProvider(AuthProvider.LOCAL)
            if (!roles.isNullOrEmpty()) replaceRoles(roles)
        }
        val saved = userRepository.save(user)
        domainEvents.raise(UserRegisteredEvent(saved.id, AuthProvider.LOCAL, byAdmin = true))
        return saved
    }

    /**
     * `%` and `_` are LIKE metacharacters. Unescaped, a search for "%" matches every row and
     * forces a full scan; the queries declare ESCAPE '\' so the escaped input is taken literally.
     */
    private fun escapeLikeWildcards(query: String?): String? = query
        ?.replace("\\", "\\\\")
        ?.replace("%", "\\%")
        ?.replace("_", "\\_")

    @Transactional(readOnly = true)
    fun findById(id: UUID): User = userRepository.requireById(id)

    @Transactional
    fun updatePassword(adminId: UUID, targetId: UUID, newPassword: String, temporary: Boolean): User {
        freshLoginGuard.requireFreshLogin()
        passwordPolicy.check(newPassword)
        val user = findById(targetId)
        user.changePassword(passwordEncoder.encode(newPassword)!!, temporary)
        user.linkProvider(AuthProvider.LOCAL)
        val saved = userRepository.save(user)
        refreshTokenRevoker.revokeAllFor(saved)
        domainEvents.raise(UserPasswordChangedEvent(saved.id))
        audit(adminId, "UPDATE_PASSWORD", targetId, after = "temporary=$temporary")
        return saved
    }

    @Transactional
    fun updateEmail(adminId: UUID, targetId: UUID, newEmail: String): User {
        freshLoginGuard.requireFreshLogin()
        val user = findById(targetId)
        if (user.email == newEmail) return user

        val existing = userRepository.findByEmailIgnoreCase(newEmail)
        if (existing != null && existing.id != targetId) {
            throw IllegalStateException("Email already in use")
        }

        val before = user.email
        user.email = newEmail
        val saved = userRepository.save(user)
        // Sessions were opened under the old address; whoever holds them must log in again.
        refreshTokenRevoker.revokeAllFor(saved)
        domainEvents.raise(UserContactChangedEvent(saved.id, UserContactChangedEvent.Channel.EMAIL))
        audit(adminId, "UPDATE_EMAIL", targetId, before = before, after = newEmail)
        return saved
    }

    @Transactional
    fun updatePhone(adminId: UUID, targetId: UUID, rawPhone: String): User {
        freshLoginGuard.requireFreshLogin()
        val phoneE164 = normalizeToE164(rawPhone)
        val user = findById(targetId)
        if (user.phone == phoneE164) return user

        val existing = userRepository.findByPhone(phoneE164)
        if (existing != null && existing.id != targetId) {
            throw IllegalStateException("Phone number already in use")
        }

        val before = user.phone
        user.phone = phoneE164
        user.linkProvider(AuthProvider.LOCAL)
        val saved = userRepository.save(user)
        domainEvents.raise(UserContactChangedEvent(saved.id, UserContactChangedEvent.Channel.PHONE))
        audit(adminId, "UPDATE_PHONE", targetId, before = before, after = phoneE164)
        return saved
    }

    @Transactional
    fun updateProfile(adminId: UUID, targetId: UUID, name: String?, picture: String?): User {
        val user = findById(targetId)
        val before = "name=${user.name},picture=${user.picture}"
        user.name = name
        user.picture = picture
        val saved = userRepository.save(user)
        audit(adminId, "UPDATE_PROFILE", targetId, before = before, after = "name=$name,picture=$picture")
        return saved
    }

    @Transactional
    fun updateRoles(adminId: UUID, targetId: UUID, roles: Set<Role>): User {
        freshLoginGuard.requireFreshLogin()
        roleService.requireKnown(roles)
        val user = findById(targetId)
        val wasAdmin = Role.ADMIN in user.roles
        val willBeAdmin = Role.ADMIN in roles

        if (wasAdmin && !willBeAdmin) {
            ensureNotLastAdmin(user)
            if (adminId == targetId) {
                throw IllegalStateException("Admin cannot remove ADMIN role from self")
            }
        }

        val before = user.roles.map { it.name }.sorted().toString()
        user.replaceRoles(roles)
        val saved = userRepository.save(user)
        // Roles travel in the access token; without this a demoted admin keeps refreshing
        // tokens that still carry the old roles.
        refreshTokenRevoker.revokeAllFor(saved)
        domainEvents.raise(UserRolesChangedEvent.of(saved.id, roles))
        audit(adminId, "UPDATE_ROLES", targetId,
            before = before,
            after = roles.map { it.name }.sorted().toString())
        return saved
    }

    @Transactional
    fun deleteUser(adminId: UUID, targetId: UUID) {
        freshLoginGuard.requireFreshLogin()
        if (adminId == targetId) {
            throw IllegalStateException("Admin cannot delete self")
        }
        val user = findById(targetId)
        if (Role.ADMIN in user.roles) {
            ensureNotLastAdmin(user)
        }
        refreshTokenRevoker.revokeAllFor(user)
        userRepository.delete(user)
        domainEvents.raise(UserDeletedEvent(targetId))
        audit(adminId, "DELETE_USER", targetId, before = "email=${user.email}")
    }

    private fun ensureNotLastAdmin(target: User) {
        // Lock first, then count in a separate statement. The locking query's own result is not
        // enough on PostgreSQL: after waiting for a concurrent demotion to commit it re-checks the
        // users rows but keeps the old snapshot of user_roles, so the just-demoted admin still
        // counted. A new statement reads the committed roles.
        userRepository.lockWithRole(Role.ADMIN)
        val adminCount = userRepository.countWithRole(Role.ADMIN)
        if (Role.ADMIN in target.roles && adminCount <= 1) {
            throw IllegalStateException("Cannot remove last ADMIN — at least one admin must remain")
        }
    }

    private fun audit(adminId: UUID, action: String, targetId: UUID?, before: String? = null, after: String? = null) {
        auditLogRepository.save(AdminAuditLog(
            adminId = adminId,
            action = action,
            targetId = targetId,
            before = before,
            after = after
        ))
        // Values stay in the audit table: before/after carry emails and phone numbers, which do
        // not belong in application logs.
        log.info("ADMIN_AUDIT admin={} action={} target={}", adminId, action, targetId)
    }
}
