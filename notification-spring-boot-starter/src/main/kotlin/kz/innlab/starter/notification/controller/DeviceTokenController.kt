package kz.innlab.starter.notification.controller

import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kz.innlab.starter.notification.dto.DeviceTokenResponse
import kz.innlab.starter.notification.dto.RegisterTokenRequest
import kz.innlab.starter.notification.dto.TopicSubscribeRequest
import kz.innlab.starter.notification.model.Platform
import kz.innlab.starter.notification.model.PushTargetType
import kz.innlab.starter.notification.service.DeviceTokenService
import kz.innlab.starter.notification.service.TopicService
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The caller's FCM device tokens and the topics those tokens are subscribed to. */
@RestController
@Tag(name = "Notifications", description = "Push notifications, device tokens, topics, preferences, and history")
@RequestMapping("/api/v1/notifications")
class DeviceTokenController(
    private val deviceTokenService: DeviceTokenService,
    private val topicService: TopicService
) {

    // --- Token management ---

    @PostMapping("/tokens")
    fun registerToken(
        @Valid @RequestBody request: RegisterTokenRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<DeviceTokenResponse> {
        val userId = UUID.fromString(jwt.subject)
        val platform = Platform.valueOf(request.platform.uppercase())
        val targetType = PushTargetType.valueOf(request.tokenType.uppercase())
        val token = deviceTokenService.register(userId, platform, request.fcmToken, request.deviceId, targetType)
        return ResponseEntity.status(201).body(DeviceTokenResponse.from(token))
    }

    @GetMapping("/tokens")
    fun listTokens(@Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt): ResponseEntity<List<DeviceTokenResponse>> {
        val userId = UUID.fromString(jwt.subject)
        val tokens = deviceTokenService.listByUser(userId).map { DeviceTokenResponse.from(it) }
        return ResponseEntity.ok(tokens)
    }

    @DeleteMapping("/tokens/{deviceId}")
    fun deleteToken(
        @PathVariable deviceId: String,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<Void> {
        val userId = UUID.fromString(jwt.subject)
        deviceTokenService.deleteByDeviceId(userId, deviceId)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/tokens")
    fun deleteAllTokens(@Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt): ResponseEntity<Void> {
        val userId = UUID.fromString(jwt.subject)
        deviceTokenService.deleteAllByUser(userId)
        return ResponseEntity.noContent().build()
    }

    // --- Topic subscriptions (of one of the caller's tokens) ---

    @PostMapping("/topics/{name}/subscribe")
    fun subscribe(
        @PathVariable name: String,
        @Valid @RequestBody request: TopicSubscribeRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<Void> {
        topicService.subscribe(UUID.fromString(jwt.subject), request.token, name)
        return ResponseEntity.ok().build()
    }

    @DeleteMapping("/topics/{name}/subscribe")
    fun unsubscribe(
        @PathVariable name: String,
        @Valid @RequestBody request: TopicSubscribeRequest,
        @Parameter(hidden = true) @AuthenticationPrincipal jwt: Jwt
    ): ResponseEntity<Void> {
        topicService.unsubscribe(UUID.fromString(jwt.subject), request.token, name)
        return ResponseEntity.ok().build()
    }
}
