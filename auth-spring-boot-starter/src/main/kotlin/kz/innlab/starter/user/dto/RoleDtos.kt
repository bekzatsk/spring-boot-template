package kz.innlab.starter.user.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kz.innlab.starter.user.service.RoleService

data class CreateRoleRequest(
    @field:NotBlank(message = "Name is required")
    @field:Pattern(
        regexp = "[A-Z][A-Z0-9_]{0,49}",
        message = "Name must be A-Z, 0-9 and _, starting with a letter, at most 50 characters"
    )
    val name: String,

    @field:Size(max = 255, message = "Description must be at most 255 characters")
    val description: String? = null
)

data class UpdateRoleRequest(
    @field:Size(max = 255, message = "Description must be at most 255 characters")
    val description: String? = null
)

data class RoleResponse(
    val name: String,
    val description: String?,
    /** USER and ADMIN: always present, never deletable. */
    val builtIn: Boolean,
    /** Users holding the role; a role with users cannot be deleted. */
    val userCount: Long
) {
    companion object {
        fun from(entry: RoleService.RoleWithUsage) = RoleResponse(
            name = entry.role.name,
            description = entry.definition?.description,
            builtIn = entry.builtIn,
            userCount = entry.userCount
        )
    }
}
