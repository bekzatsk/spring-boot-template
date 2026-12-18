package kz.innlab.starter.notification.controller

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kz.innlab.starter.notification.dto.NotificationPreferenceRequest
import kz.innlab.starter.notification.dto.NotificationPreferenceResponse
import kz.innlab.starter.notification.model.NotificationChannel
import kz.innlab.starter.notification.service.NotificationPreferenceService
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The caller's per-channel opt-outs. */
@RestController
@Tag(name = "Notifications", description = "Push notifications, device tokens, topics, preferences, and history")
@RequestMapping("/api/v1/notifications")
class NotificationPreferenceController(
    private val notificationPreferenceService: NotificationPreferenceService
) {

    @GetMapping("/preferences")
    fun getPreferences(@Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt): ResponseEntity<NotificationPreferenceResponse> {
        val userId = UUID.fromString(jwt.subject)
        return ResponseEntity.ok(NotificationPreferenceResponse.from(notificationPreferenceService.getPreferences(userId)))
    }

    @PutMapping("/preferences")
    fun updatePreferences(
        @Valid @RequestBody request: NotificationPreferenceRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<NotificationPreferenceResponse> {
        val userId = UUID.fromString(jwt.subject)
        val updates = mutableMapOf<NotificationChannel, Boolean>()
        request.push?.let { updates[NotificationChannel.PUSH] = it }
        request.email?.let { updates[NotificationChannel.EMAIL] = it }
        notificationPreferenceService.updatePreferences(userId, updates)
        return ResponseEntity.ok(NotificationPreferenceResponse.from(notificationPreferenceService.getPreferences(userId)))
    }
}
