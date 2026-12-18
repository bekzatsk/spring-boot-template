package kz.innlab.starter.user.dto

import jakarta.validation.constraints.NotBlank

data class AdminUpdatePasswordRequest(
    @field:NotBlank(message = "Password is required")
    val newPassword: String,

    val temporary: Boolean = false
)
