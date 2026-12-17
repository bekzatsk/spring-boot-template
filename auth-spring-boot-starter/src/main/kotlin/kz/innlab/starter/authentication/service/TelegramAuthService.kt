package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.TelegramInitResponse
import kz.innlab.starter.authentication.dto.TelegramResendResponse
import kz.innlab.starter.authentication.dto.TelegramStatusResponse
import kz.innlab.starter.authentication.dto.TelegramVerifyError
import kz.innlab.starter.authentication.dto.TelegramVerifyResponse
import kz.innlab.starter.authentication.model.TelegramAuthSession
import kz.innlab.starter.authentication.model.TelegramSessionStatus
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import kz.innlab.starter.shared.ratelimit.RateLimitExceededException
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.user.service.UserService
import kz.innlab.starter.config.TelegramAuthProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * Telegram login from the site's side: opening a session ([initSession], limited per address),
 * its status, checking the code the bot sent and issuing tokens ([verifyCode]), resending the code.
 * The bot's side of the dialog is [TelegramBotConversation].
 */
@Service
@ConditionalOnProperty(name = ["app.auth.telegram.enabled"], havingValue = "true")
class TelegramAuthService(
    private val sessionRepository: TelegramAuthSessionRepository,
    private val telegramBotService: TelegramBotService,
    private val userService: UserService,
    private val authTokenIssuer: AuthTokenIssuer,
    private val verificationCodeService: VerificationCodeService,
    private val afterCommitRunner: AfterCommitRunner,
    private val messages: TelegramBotMessages,
    private val telegramProperties: TelegramAuthProperties,
    private val authMessages: TelegramAuthMessages = DefaultTelegramAuthMessages(),
    // Only for the deprecated handleWebhook* delegates below.
    private val botConversation: TelegramBotConversation = TelegramBotConversation(
        sessionRepository, telegramBotService, userService, verificationCodeService,
        afterCommitRunner, messages, telegramProperties
    )
) {


    @Transactional
    fun initSession(ipAddress: String?): TelegramInitResponse {
        if (ipAddress != null) {
            val oneHourAgo = Instant.now().minusSeconds(3600)
            val count = sessionRepository.countByIpAddressAndCreatedAtAfter(ipAddress, oneHourAgo)
            if (count >= telegramProperties.maxSessionsPerIpPerHour) {
                throw IllegalStateException("Too many sessions. Please try again later.")
            }
        }

        val sessionId = UUID.randomUUID().toString()
        val expiresAt = Instant.now().plusSeconds(telegramProperties.sessionTtlSeconds)

        val session = TelegramAuthSession(
            sessionId = sessionId,
            expiresAt = expiresAt
        ).apply {
            this.ipAddress = ipAddress
        }
        sessionRepository.save(session)

        val normalizedBotUsername = telegramProperties.botUsername.removePrefix("@")
        val botUrl = "https://t.me/$normalizedBotUsername?start=$sessionId"
        return TelegramInitResponse(
            sessionId = sessionId,
            botUrl = botUrl,
            botUsername = normalizedBotUsername,
            expiresAt = expiresAt
        )
    }

    // The bot dialog moved to TelegramBotConversation. These stay for one release because a consumer
    // may call them directly; @Transactional keeps them transactional when the conversation they
    // reach is not a Spring proxy (a TelegramAuthService built by hand without one).

    @Deprecated(
        "The bot dialog is TelegramBotConversation; to be removed in the next release.",
        ReplaceWith("telegramBotConversation.handleWebhookStart(sessionId, telegramUserId, telegramUsername, chatId)")
    )
    @Transactional
    fun handleWebhookStart(sessionId: String, telegramUserId: Long, telegramUsername: String?, chatId: Long) =
        botConversation.handleWebhookStart(sessionId, telegramUserId, telegramUsername, chatId)

    @Deprecated(
        "The bot dialog is TelegramBotConversation; to be removed in the next release.",
        ReplaceWith("telegramBotConversation.handleWebhookContact(telegramUserId, chatId, contactUserId, rawPhone)")
    )
    @Transactional
    fun handleWebhookContact(telegramUserId: Long, chatId: Long, contactUserId: Long?, rawPhone: String?) =
        botConversation.handleWebhookContact(telegramUserId, chatId, contactUserId, rawPhone)

    @Deprecated(
        "The bot dialog is TelegramBotConversation; to be removed in the next release.",
        ReplaceWith("telegramBotConversation.handleWebhookText(telegramUserId, chatId)")
    )
    @Transactional(readOnly = true)
    fun handleWebhookText(telegramUserId: Long, chatId: Long) =
        botConversation.handleWebhookText(telegramUserId, chatId)

    @Deprecated(
        "The bot dialog is TelegramBotConversation; to be removed in the next release.",
        ReplaceWith("telegramBotConversation.handleWebhookDefault(chatId)")
    )
    fun handleWebhookDefault(chatId: Long) = botConversation.handleWebhookDefault(chatId)

    @Deprecated(
        "The bot dialog is TelegramBotConversation; to be removed in the next release.",
        ReplaceWith("telegramBotConversation.handleWebhookHelp(chatId)")
    )
    fun handleWebhookHelp(chatId: Long) = botConversation.handleWebhookHelp(chatId)

    @Transactional
    fun verifyCode(sessionId: String, code: String): TelegramVerifyResponse {
        val session = sessionRepository.findBySessionId(sessionId)
            ?: return TelegramVerifyResponse(
                verified = false,
                error = TelegramVerifyError.INVALID_SESSION,
                message = authMessages.verifyError(TelegramVerifyError.INVALID_SESSION)
            )

        if (session.status == TelegramSessionStatus.EXPIRED || session.expiresAt <= Instant.now()) {
            session.status = TelegramSessionStatus.EXPIRED
            sessionRepository.save(session)
            return TelegramVerifyResponse(
                verified = false,
                error = TelegramVerifyError.SESSION_EXPIRED,
                message = authMessages.verifyError(TelegramVerifyError.SESSION_EXPIRED)
            )
        }

        if (session.status == TelegramSessionStatus.VERIFIED) {
            return TelegramVerifyResponse(
                verified = false,
                error = TelegramVerifyError.ALREADY_VERIFIED,
                message = authMessages.verifyError(TelegramVerifyError.ALREADY_VERIFIED)
            )
        }

        if (session.status != TelegramSessionStatus.CODE_SENT) return codeNotSent()

        // A session that was waiting for a code across the upgrade to verification_codes has none.
        val verificationId = session.verificationId ?: return codeNotSent()
        val telegramUserId = requireNotNull(session.telegramUserId) {
            "Telegram session with a code but no telegramUserId: ${session.sessionId}"
        }

        // Attempts are counted on the code in their own transaction and survive any rollback here;
        // the guessing budget spans every code of this Telegram user, resends included.
        try {
            verificationCodeService.verifyCode(
                verificationId, telegramUserId.toString(), VerificationPurpose.TELEGRAM_LOGIN, code
            )
        } catch (e: RateLimitExceededException) {
            return maxAttempts()
        } catch (e: BadCredentialsException) {
            val attemptsLeft = verificationCodeService.attemptsLeft(verificationId)
            return if (attemptsLeft == 0) {
                maxAttempts()
            } else {
                // Null: the code is used, expired or replaced by a newer session of this user.
                TelegramVerifyResponse(
                    verified = false,
                    error = TelegramVerifyError.INVALID_CODE,
                    attemptsLeft = attemptsLeft,
                    message = authMessages.verifyError(TelegramVerifyError.INVALID_CODE)
                )
            }
        }

        session.status = TelegramSessionStatus.VERIFIED
        session.verifiedAt = Instant.now()
        sessionRepository.save(session)
        val user = userService.findOrCreateTelegramUser(
            telegramUserId = telegramUserId,
            telegramUsername = session.telegramUsername,
            phoneE164 = session.phone
        )
        val tokens = authTokenIssuer.issue(user)

        return TelegramVerifyResponse(
            verified = true,
            telegramUserId = telegramUserId,
            telegramUsername = session.telegramUsername,
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken
        )
    }

    private fun codeNotSent() = TelegramVerifyResponse(
        verified = false,
        error = TelegramVerifyError.CODE_NOT_SENT,
        message = authMessages.verifyError(TelegramVerifyError.CODE_NOT_SENT)
    )

    private fun maxAttempts() = TelegramVerifyResponse(
        verified = false,
        error = TelegramVerifyError.MAX_ATTEMPTS,
        message = authMessages.verifyError(TelegramVerifyError.MAX_ATTEMPTS)
    )

    @Transactional
    fun resendCode(sessionId: String): TelegramResendResponse {
        val session = sessionRepository.findBySessionId(sessionId)
            ?: throw IllegalArgumentException("Session not found")

        if (session.status == TelegramSessionStatus.EXPIRED || session.expiresAt <= Instant.now()) {
            session.status = TelegramSessionStatus.EXPIRED
            sessionRepository.save(session)
            throw IllegalStateException("Session expired")
        }

        if (session.status == TelegramSessionStatus.VERIFIED) {
            throw IllegalStateException("Session already verified")
        }

        if (session.telegramChatId == null) {
            throw IllegalStateException("Telegram bot not connected yet. Please open the bot first.")
        }

        // Without this a resend would deliver the code and skip the phone the session still needs.
        if (session.status == TelegramSessionStatus.PHONE_REQUESTED) {
            throw IllegalStateException("Share your phone number in the Telegram bot first.")
        }

        // Per-session throttling, on top of VerificationCodeService's per-user cooldown, send limits
        // and guessing budget: a resend must not hand out a fresh set of guesses on demand.
        val now = Instant.now()
        val lastSentAt = session.codeSentAt
        if (lastSentAt != null && lastSentAt.plusSeconds(telegramProperties.resendCooldownSeconds) > now) {
            throw IllegalStateException("Please wait before requesting a new code")
        }
        if (session.resendCount >= telegramProperties.maxResendsPerSession) {
            throw IllegalStateException("Resend limit reached for this session. Start a new session.")
        }

        val telegramUserId = requireNotNull(session.telegramUserId)
        // The resend request comes from the user, so the per-client limit is charged to its address.
        val issued = verificationCodeService.createCode(telegramUserId.toString(), VerificationPurpose.TELEGRAM_LOGIN)

        // Counted only now: a refused issuance above throws and uses up no resend.
        session.resendCount++
        session.verificationId = issued.verificationId
        session.codeSentAt = now
        session.status = TelegramSessionStatus.CODE_SENT
        sessionRepository.save(session)

        val chatId = requireNotNull(session.telegramChatId)
        afterCommitRunner.run {
            telegramBotService.sendMessage(
                chatId,
                messages.resentVerificationCode(issued.code, telegramProperties.sessionTtlSeconds / 60)
            )
        }

        return TelegramResendResponse(
            sent = true,
            // VerificationCodeService allows one code a minute per user whatever the session allows.
            cooldown = maxOf(telegramProperties.resendCooldownSeconds, issued.retryAfterSeconds),
            message = authMessages.codeResent()
        )
    }

    fun getSessionStatus(sessionId: String): TelegramStatusResponse {
        val session = sessionRepository.findBySessionId(sessionId)
            ?: throw IllegalArgumentException("Session not found")

        val effectiveStatus = if (session.expiresAt <= Instant.now() && session.status != TelegramSessionStatus.VERIFIED) {
            TelegramSessionStatus.EXPIRED
        } else {
            session.status
        }

        return TelegramStatusResponse(
            status = effectiveStatus.name.lowercase(),
            telegramConnected = session.telegramUserId != null,
            phoneRequired = effectiveStatus == TelegramSessionStatus.PHONE_REQUESTED,
            expiresAt = session.expiresAt
        )
    }
}
