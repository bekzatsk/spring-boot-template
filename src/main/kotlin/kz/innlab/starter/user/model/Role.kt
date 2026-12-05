package kz.innlab.starter.user.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonValue

/**
 * A role name, such as `USER`, `ADMIN` or one an admin created at runtime.
 *
 * This was an enum until 0.1.9. An enum compiled into the starter could not be extended, so an
 * application had no way to give its users a role of its own. The starter's own roles are the
 * constants [USER] and [ADMIN]; others live in the `roles` table ([RoleDefinition]), managed
 * through [kz.innlab.starter.user.service.RoleService], which refuses unknown roles on assignment.
 *
 * A role travels in the access token as its [name] and becomes the authority `ROLE_<name>`, so
 * `hasRole('MANAGER')` checks it. Names are upper-case letters, digits and underscores, starting
 * with a letter, at most 50 characters (the width of `user_roles.role`).
 */
class Role private constructor(@get:JsonValue val name: String) : Comparable<Role> {

    override fun equals(other: Any?): Boolean = other is Role && other.name == name

    override fun hashCode(): Int = name.hashCode()

    override fun toString(): String = name

    override fun compareTo(other: Role): Int = name.compareTo(other.name)

    companion object {
        private val NAME = Regex("[A-Z][A-Z0-9_]{0,49}")

        /** Every account has it; new accounts start with it. */
        @JvmField
        val USER = Role("USER")

        /** Opens the starter's admin endpoints. At least one account always keeps it. */
        @JvmField
        val ADMIN = Role("ADMIN")

        /** The starter's own roles: always present, never deletable. */
        @JvmField
        val BUILT_IN: Set<Role> = setOf(USER, ADMIN)

        /**
         * The role with this name. Checks the spelling only: whether the
         * role exists is [kz.innlab.starter.user.service.RoleService]'s question, asked on
         * assignment, not on read.
         */
        @JvmStatic
        @JsonCreator
        fun of(name: String): Role {
            require(NAME.matches(name)) {
                "Invalid role name '$name': use A-Z, 0-9 and _, starting with a letter, at most 50 characters"
            }
            return when (name) {
                USER.name -> USER
                ADMIN.name -> ADMIN
                else -> Role(name)
            }
        }
    }
}
