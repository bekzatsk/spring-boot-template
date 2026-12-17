package kz.innlab.starter.authentication.dto

import org.springframework.http.HttpStatus

/**
 * Why `POST /api/v1/auth/telegram/verify` refused, with the status it answers. Written to JSON by
 * name (`"error": "INVALID_CODE"`), as the plain strings it replaces were.
 */
enum class TelegramVerifyError(val status: HttpStatus) {
    INVALID_SESSION(HttpStatus.BAD_REQUEST),
    SESSION_EXPIRED(HttpStatus.BAD_REQUEST),
    ALREADY_VERIFIED(HttpStatus.BAD_REQUEST),
    CODE_NOT_SENT(HttpStatus.BAD_REQUEST),
    INVALID_CODE(HttpStatus.BAD_REQUEST),
    MAX_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS)
}
