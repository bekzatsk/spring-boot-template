package kz.innlab.starter.user.event

import kz.innlab.starter.shared.event.DomainEvent
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import java.time.Instant
import java.util.UUID

/*
 * Events about a user account. Each carries the user id only, never the email or phone: see
 * DomainEvent. The `type` strings are part of the contract with whatever consumes the broker
 * topic; do not rename them.
 */

/** A new account exists: self sign-up through any provider, or created by an admin. */
data class UserRegisteredEvent(
    val userId: UUID,
    val provider: AuthProvider,
    val byAdmin: Boolean = false,
    override val eventId: UUID = UUID.randomUUID(),
    override val occurredAt: Instant = Instant.now()
) : DomainEvent {
    override val type: String get() = "user.registered"
}

/** The account was deleted. Its id no longer resolves. */
data class UserDeletedEvent(
    val userId: UUID,
    override val eventId: UUID = UUID.randomUUID(),
    override val occurredAt: Instant = Instant.now()
) : DomainEvent {
    override val type: String get() = "user.deleted"
}

/** The password was set or changed: by the user, through a reset, or by an admin. */
data class UserPasswordChangedEvent(
    val userId: UUID,
    override val eventId: UUID = UUID.randomUUID(),
    override val occurredAt: Instant = Instant.now()
) : DomainEvent {
    override val type: String get() = "user.password-changed"
}

/** The account's email or phone changed. */
data class UserContactChangedEvent(
    val userId: UUID,
    val channel: Channel,
    override val eventId: UUID = UUID.randomUUID(),
    override val occurredAt: Instant = Instant.now()
) : DomainEvent {
    override val type: String get() = "user.contact-changed"

    enum class Channel { EMAIL, PHONE }
}

/** An admin replaced the account's roles. */
data class UserRolesChangedEvent(
    val userId: UUID,
    val roles: Set<String>,
    override val eventId: UUID = UUID.randomUUID(),
    override val occurredAt: Instant = Instant.now()
) : DomainEvent {
    override val type: String get() = "user.roles-changed"

    companion object {
        fun of(userId: UUID, roles: Set<Role>) = UserRolesChangedEvent(userId, roles.map { it.name }.toSortedSet())
    }
}
