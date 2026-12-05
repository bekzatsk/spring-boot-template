package kz.innlab.starter.user.service

import kz.innlab.starter.shared.error.ResourceNotFoundException
import kz.innlab.starter.user.model.AdminAuditLog
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.RoleDefinition
import kz.innlab.starter.user.repository.AdminAuditLogRepository
import kz.innlab.starter.user.repository.RoleDefinitionRepository
import kz.innlab.starter.user.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * The roles an account may hold, kept in the `roles` table and managed at runtime.
 *
 * [Role.BUILT_IN] (`USER`, `ADMIN`) always exist and cannot be deleted. Any other role can be
 * created and deleted, but not deleted while a user still holds it. Roles are checked when they
 * are assigned ([requireKnown]), not when users are read.
 */
@Service
class RoleService(
    private val roleRepository: RoleDefinitionRepository,
    private val userRepository: UserRepository,
    private val auditLogRepository: AdminAuditLogRepository
) {

    data class RoleWithUsage(val definition: RoleDefinition?, val role: Role, val userCount: Long) {
        val builtIn: Boolean get() = role in Role.BUILT_IN
    }

    /** Built-in roles first, then the others by name, each with how many users hold it. */
    @Transactional(readOnly = true)
    fun list(): List<RoleWithUsage> {
        val counts = userRepository.countUsersPerRole().associate { (it[0] as Role) to (it[1] as Long) }
        val stored = roleRepository.findAllByOrderByNameAsc().associateBy { it.role }
        val builtIn = Role.BUILT_IN.map { RoleWithUsage(stored[it], it, counts[it] ?: 0) }
        val custom = stored.filterKeys { it !in Role.BUILT_IN }.values
            .map { RoleWithUsage(it, it.role, counts[it.role] ?: 0) }
        return builtIn + custom
    }

    /** @throws IllegalArgumentException (400) for a malformed name, IllegalStateException (409) if it exists. */
    @Transactional
    fun create(adminId: UUID?, name: String, description: String?): RoleDefinition {
        val role = Role.of(name)
        check(role !in Role.BUILT_IN && !roleRepository.existsByName(role.name)) { "Role ${role.name} already exists" }
        val saved = roleRepository.save(RoleDefinition(role.name, description?.takeIf { it.isNotBlank() }))
        audit(adminId, "CREATE_ROLE", after = role.name)
        return saved
    }

    @Transactional
    fun updateDescription(adminId: UUID?, name: String, description: String?): RoleDefinition {
        val definition = roleRepository.lockByName(Role.of(name).name)
            ?: throw ResourceNotFoundException("Role not found")
        val before = definition.description
        definition.description = description?.takeIf { it.isNotBlank() }
        audit(adminId, "UPDATE_ROLE", before = "${definition.name}: $before", after = "${definition.name}: ${definition.description}")
        return roleRepository.save(definition)
    }

    /**
     * @throws IllegalStateException (409) for a built-in role or one a user still holds;
     *   ResourceNotFoundException (404) if there is no such role.
     */
    @Transactional
    fun delete(adminId: UUID?, name: String) {
        val role = Role.of(name)
        check(role !in Role.BUILT_IN) { "Role ${role.name} is built in and cannot be deleted" }
        // Lock first, then count in a separate statement: an assignment in flight holds a share
        // lock on this row (requireKnown), so the count below sees it once it commits.
        val definition = roleRepository.lockByName(role.name) ?: throw ResourceNotFoundException("Role not found")
        val holders = userRepository.countWithRole(role)
        check(holders == 0L) { "Role ${role.name} is assigned to $holders user(s); remove it from them first" }
        roleRepository.delete(definition)
        audit(adminId, "DELETE_ROLE", before = role.name)
    }

    @Transactional(readOnly = true)
    fun exists(role: Role): Boolean = role in Role.BUILT_IN || roleRepository.existsByName(role.name)

    /**
     * Refuses roles that do not exist, and share-locks the ones that do until the caller's
     * transaction ends, so none of them can be deleted before the assignment commits.
     *
     * @throws IllegalArgumentException (400) naming the unknown roles.
     */
    @Transactional
    fun requireKnown(roles: Collection<Role>) {
        val custom = roles.filterNot { it in Role.BUILT_IN }.map { it.name }.toSet()
        if (custom.isEmpty()) return
        val found = roleRepository.lockAllByNameIn(custom).map { it.name }.toSet()
        val unknown = custom - found
        require(unknown.isEmpty()) { "Unknown role(s) ${unknown.sorted()}; create them first" }
    }

    private fun audit(adminId: UUID?, action: String, before: String? = null, after: String? = null) {
        // Roles created from code (a consumer's seeding, for example) have no admin to record.
        if (adminId == null) return
        auditLogRepository.save(AdminAuditLog(adminId = adminId, action = action, before = before, after = after))
    }
}
