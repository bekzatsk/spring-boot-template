package kz.innlab.starter.user.model

import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.Convert
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.MapKeyColumn
import jakarta.persistence.MapKeyEnumerated
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import kz.innlab.starter.shared.model.BaseEntity
import org.hibernate.annotations.BatchSize
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.Instant

/**
 * The four @ElementCollection fields stay EAGER because callers read them outside the loading
 * transaction (token issuance runs after the provider services' DB work, and open-in-view is off).
 * Hibernate cannot join several bag collections in one query, so each would otherwise cost one
 * extra SELECT per user; @BatchSize collapses those into batched IN queries per page.
 * Endpoints that don't need the collections at all should query a projection instead
 * (see UserRepository.searchSummaries).
 */
@Entity
@Table(name = "users", schema = "auth")
class User(
    @Column(nullable = false)
    var email: String,
) : BaseEntity() {

    var name: String? = null

    var picture: String? = null

    @Column(name = "password_hash")
    var passwordHash: String? = null  // Only set for LOCAL email provider

    @Column(name = "password_temporary", nullable = false)
    var passwordTemporary: Boolean = false  // Admin-set temp password; user must change on next login

    @Column(name = "email_verified", nullable = false)
    var emailVerified: Boolean = true  // Default true; LOCAL registrations start false until a code sent to the address is used

    @Column(name = "phone", unique = true)
    var phone: String? = null  // E.164 format; set for LOCAL phone users

    @Column(name = "telegram_user_id", unique = true)
    var telegramUserId: Long? = null

    @Column(name = "telegram_username")
    var telegramUsername: String? = null

    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @Enumerated(EnumType.STRING)
    @CollectionTable(
        name = "user_providers",
        schema = "auth",
        joinColumns = [JoinColumn(name = "user_id")],
        uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "provider"])]
    )
    @Column(name = "provider")
    var providers: MutableSet<AuthProvider> = mutableSetOf()

    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
        name = "user_provider_ids",
        schema = "auth",
        joinColumns = [JoinColumn(name = "user_id")],
        uniqueConstraints = [
            UniqueConstraint(columnNames = ["user_id", "provider"]),
            UniqueConstraint(columnNames = ["provider", "provider_id"])
        ]
    )
    @MapKeyEnumerated(EnumType.STRING)
    @MapKeyColumn(name = "provider")
    @Column(name = "provider_id")
    var providerIds: MutableMap<AuthProvider, String> = mutableMapOf()

    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @Convert(converter = RoleConverter::class)
    @CollectionTable(name = "user_roles", schema = "auth", joinColumns = [JoinColumn(name = "user_id")])
    @Column(name = "role")
    var roles: MutableSet<Role> = mutableSetOf(Role.USER)

    @BatchSize(size = 100)
    @ElementCollection(fetch = FetchType.EAGER)
    @Enumerated(EnumType.STRING)
    @CollectionTable(
        name = "user_required_actions",
        schema = "auth",
        joinColumns = [JoinColumn(name = "user_id")],
        uniqueConstraints = [UniqueConstraint(columnNames = ["user_id", "action"])]
    )
    @Column(name = "action")
    var requiredActions: MutableSet<RequiredAction> = mutableSetOf()

    /**
     * Links a login provider to this account, optionally recording the provider's own user id.
     * Idempotent — re-linking an already linked provider is a no-op.
     *
     * The rule lived inline at seventeen call sites across four services, several of which
     * remembered to add the provider but not its id.
     */
    fun linkProvider(provider: AuthProvider, providerId: String? = null) {
        providers.add(provider)
        if (providerId != null) {
            providerIds[provider] = providerId
        }
    }

    /**
     * Sets the password hash. A [temporary] password (admin-issued) forces a change on next login,
     * a permanent one clears that requirement: the flag and the required action move together.
     */
    fun changePassword(newPasswordHash: String, temporary: Boolean = false) {
        passwordHash = newPasswordHash
        passwordTemporary = temporary
        if (temporary) {
            requiredActions.add(RequiredAction.UPDATE_PASSWORD)
        } else {
            requiredActions.remove(RequiredAction.UPDATE_PASSWORD)
        }
    }

    /** Ownership of [email] is proven: it counts as verified and stops gating the APIs. */
    fun markEmailVerified() {
        emailVerified = true
        requiredActions.remove(RequiredAction.VERIFY_EMAIL)
    }

    fun replaceRoles(newRoles: Set<Role>) {
        roles.clear()
        roles.addAll(newRoles)
    }

    /**
     * Someone else just proved they own this account's email. Whatever the unverified registrant
     * attached and could use to get back in (password, phone) is dropped; sessions and devices are
     * revoked by the caller through their ports.
     */
    fun dropUnprovenCredentials() {
        passwordHash = null
        phone = null
    }

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
}
