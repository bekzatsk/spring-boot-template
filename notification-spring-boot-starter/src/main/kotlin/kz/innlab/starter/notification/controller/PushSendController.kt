package kz.innlab.starter.notification.controller

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kz.innlab.starter.notification.dto.NotificationHistoryResponse
import kz.innlab.starter.notification.dto.NotificationSendResponse
import kz.innlab.starter.notification.dto.SendMulticastRequest
import kz.innlab.starter.notification.dto.SendToTokenRequest
import kz.innlab.starter.notification.dto.SendToTopicRequest
import kz.innlab.starter.notification.service.NotificationService
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Sending push notifications and the caller's history of them. Registered under the bean name
 * `notificationController`, which it took over from the former `NotificationController`.
 */
@RestController
@Tag(name = "Notifications", description = "Push notifications, device tokens, topics, preferences, and history")
@RequestMapping("/api/v1/notifications")
class PushSendController(
    private val notificationService: NotificationService
) {

    // --- Send notifications ---

    @PostMapping("/send/token")
    fun sendToToken(
        @Valid @RequestBody request: SendToTokenRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<NotificationSendResponse> {
        val userId = UUID.fromString(jwt.subject)
        val historyId = notificationService.sendToToken(userId, request.token, request.title, request.body, request.data)
            ?: return ResponseEntity.ok(NotificationSendResponse.skipped("PUSH notifications disabled"))
        return ResponseEntity.accepted().body(NotificationSendResponse.queued(historyId))
    }

    @PostMapping("/send/multicast")
    fun sendMulticast(
        @Valid @RequestBody request: SendMulticastRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<NotificationSendResponse> {
        val userId = UUID.fromString(jwt.subject)
        val historyId = notificationService.sendMulticast(userId, request.tokens, request.title, request.body, request.data)
            ?: return ResponseEntity.ok(NotificationSendResponse.skipped("PUSH notifications disabled"))
        return ResponseEntity.accepted().body(NotificationSendResponse.queued(historyId))
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/send/topic")
    fun sendToTopic(
        @Valid @RequestBody request: SendToTopicRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<NotificationSendResponse> {
        val userId = UUID.fromString(jwt.subject)
        val historyId = notificationService.sendToTopic(userId, request.topic, request.title, request.body, request.data)
            ?: return ResponseEntity.ok(NotificationSendResponse.skipped("PUSH notifications disabled"))
        return ResponseEntity.accepted().body(NotificationSendResponse.queued(historyId))
    }

    // --- History ---

    @GetMapping("/history")
    fun getHistory(
        @RequestParam(required = false) cursor: UUID?,
        @RequestParam(defaultValue = "20") size: Int,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<List<NotificationHistoryResponse>> {
        val userId = UUID.fromString(jwt.subject)
        val history = notificationService.getHistory(userId, cursor, size.coerceIn(1, 100))
        return ResponseEntity.ok(history.map { NotificationHistoryResponse.from(it) })
    }
}
