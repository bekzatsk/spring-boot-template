package kz.innlab.starter.authentication.controller

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import kz.innlab.starter.authentication.dto.TelegramInitResponse
import kz.innlab.starter.authentication.dto.TelegramResendRequest
import kz.innlab.starter.authentication.dto.TelegramResendResponse
import kz.innlab.starter.authentication.dto.TelegramStatusResponse
import kz.innlab.starter.authentication.dto.TelegramVerifyRequest
import kz.innlab.starter.authentication.dto.TelegramVerifyResponse
import kz.innlab.starter.authentication.service.TelegramAuthService
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.shared.client.ClientAddressResolver
import kz.innlab.starter.shared.client.ClientAddresses
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@Tag(name = "Authentication", description = "Public auth endpoints - no JWT required")
@RequestMapping("/api/v1/auth/telegram")
@ConditionalOnProperty(name = ["app.auth.telegram.enabled"], havingValue = "true")
class TelegramAuthController(
    private val telegramAuthService: TelegramAuthService,
    private val clientAddressResolver: ClientAddressResolver,
    private val telegramProperties: TelegramAuthProperties
) {

    @Operation(summary = "Initialize Telegram auth session", security = [])
    @PostMapping("/init")
    fun initSession(request: HttpServletRequest): ResponseEntity<TelegramInitResponse> {
        // The per-IP session limit and, later, the code the bot sends for this session are charged
        // to this address. X-Forwarded-For is client-controlled: it counts only under
        // trust-forwarded-headers, behind a proxy that overwrites it; otherwise the resolver decides.
        val forwarded = if (telegramProperties.trustForwardedHeaders) {
            ClientAddresses.firstForwardedHop(request.getHeader("X-Forwarded-For"))
        } else {
            null
        }
        val response = telegramAuthService.initSession(forwarded ?: clientAddressResolver.current())
        return ResponseEntity.status(HttpStatus.CREATED).body(response)
    }

    @Operation(summary = "Verify Telegram auth code", security = [])
    @PostMapping("/verify")
    fun verifyCode(@Valid @RequestBody request: TelegramVerifyRequest): ResponseEntity<TelegramVerifyResponse> {
        val response = telegramAuthService.verifyCode(request.sessionId, request.code)
        val status = response.error?.status ?: HttpStatus.OK
        return ResponseEntity.status(status).body(response)
    }

    @Operation(summary = "Resend verification code to Telegram", security = [])
    @PostMapping("/resend")
    fun resendCode(@Valid @RequestBody request: TelegramResendRequest): ResponseEntity<TelegramResendResponse> =
        ResponseEntity.ok(telegramAuthService.resendCode(request.sessionId))

    @Operation(summary = "Check Telegram auth session status", security = [])
    @GetMapping("/status/{sessionId}")
    fun getSessionStatus(@PathVariable sessionId: String): ResponseEntity<TelegramStatusResponse> {
        val response = telegramAuthService.getSessionStatus(sessionId)
        return ResponseEntity.ok(response)
    }
}
