package kz.innlab.starter.user.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import kz.innlab.starter.shared.model.BaseEntity
import org.hibernate.annotations.CreationTimestamp
import java.time.Instant

/**
 * A role that exists, as a row in `roles`. Users hold roles by name ([Role]) in `user_roles`, which
 * has a foreign key to [name], so a role still assigned cannot be deleted.
 *
 * `USER` and `ADMIN` ([Role.BUILT_IN]) are seeded by the migration and can never be deleted.
 */
@Entity
@Table(name = "roles", schema = "auth")
class RoleDefinition(
    @Column(name = "name", nullable = false, unique = true, length = 50, updatable = false)
    val name: String,

    @Column(name = "description", length = 255)
    var description: String? = null
) : BaseEntity() {

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null

    val role: Role get() = Role.of(name)

    val builtIn: Boolean get() = role in Role.BUILT_IN
}
