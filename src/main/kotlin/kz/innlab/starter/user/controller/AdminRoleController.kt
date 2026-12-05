package kz.innlab.starter.user.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kz.innlab.starter.user.dto.CreateRoleRequest
import kz.innlab.starter.user.dto.RoleResponse
import kz.innlab.starter.user.dto.UpdateRoleRequest
import kz.innlab.starter.user.service.RoleService
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin Roles", description = "Admin-only role management")
@RequestMapping("/api/v1/admin/roles")
class AdminRoleController(private val roleService: RoleService) {

    @Operation(summary = "List roles with how many users hold each. USER and ADMIN come first.")
    @GetMapping
    fun list(): ResponseEntity<List<RoleResponse>> =
        ResponseEntity.ok(roleService.list().map(RoleResponse::from))

    @Operation(summary = "Create a role. 409 if it exists.")
    @PostMapping
    fun create(
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt,
        @Valid @RequestBody request: CreateRoleRequest
    ): ResponseEntity<RoleResponse> {
        val created = roleService.create(UUID.fromString(jwt.subject), request.name, request.description)
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(RoleResponse(created.name, created.description, builtIn = false, userCount = 0))
    }

    @Operation(summary = "Change a role's description.")
    @PatchMapping("/{name}")
    fun update(
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt,
        @PathVariable name: String,
        @Valid @RequestBody request: UpdateRoleRequest
    ): ResponseEntity<RoleResponse> {
        roleService.updateDescription(UUID.fromString(jwt.subject), name, request.description)
        return ResponseEntity.ok(RoleResponse.from(roleService.list().first { it.role.name == name }))
    }

    @Operation(summary = "Delete a role. 409 for USER/ADMIN or a role still assigned to a user.")
    @DeleteMapping("/{name}")
    fun delete(
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt,
        @PathVariable name: String
    ): ResponseEntity<Void> {
        roleService.delete(UUID.fromString(jwt.subject), name)
        return ResponseEntity.noContent().build()
    }
}
