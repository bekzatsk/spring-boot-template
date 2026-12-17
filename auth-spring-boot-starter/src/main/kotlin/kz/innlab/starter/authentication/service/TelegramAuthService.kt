package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.TelegramInitResponse
import kz.innlab.starter.authentication.dto.TelegramResendResponse
import kz.innlab.starter.authentication.dto.TelegramStatusResponse
import kz.innlab.starter.authentication.dto.TelegramVerifyResponse
import kz.innlab.starter.authentication.model.TelegramAuthSession
import kz.innlab.starter.authentication.model.TelegramSessionStatus
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import kz.innlab.starter.authentication.dto.IssuedCode
import kz.innlab.starter.shared.ratelimit.RateLimitExceededException
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.user.service.UserService
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.shared.util.normalizeToE164
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
@ConditionalOnProperty(name = ["app.auth.telegram.enabled"], havingValue = "true")
class TelegramAuthService(
    private val sessionRepository: TelegramAuthSessionRepository,
    private val telegramBotService: TelegramBotService,
    private val userService: UserService,
    private val authTokenIssuer: AuthTokenIssuer,
    private val verificationCodeService: VerificationCodeService,
    private val rateLimiter: RateLimiter,
    private val afterCommitRunner: AfterCommitRunner,
    private val messages: TelegramBotMessages,
    private val telegramProperties: TelegramAuthProperties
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

    @Transactional
    fun handleWebhookStart(sessionId: String, telegramUserId: Long, telegramUsername: String?, chatId: Long) {
        val session = sessionRepository.findBySessionId(sessionId) ?: return
        if (session.status != TelegramSessionStatus.PENDING) return
        if (session.expiresAt <= Instant.now()) {
            session.status = TelegramSessionStatus.EXPIRED
            sessionRepository.save(session)
            // Telegram API calls are deferred to after commit so the HTTP round-trip never holds
            // the DB transaction open (and never fires for rolled-back state).
            afterCommitRunner.run {
                telegramBotService.sendMessage(chatId, messages.sessionExpired())
            }
            return
        }

        val oneHourAgo = Instant.now().minusSeconds(3600)
        val telegramSessionCount = sessionRepository.countByTelegramUserIdAndCreatedAtAfter(telegramUserId, oneHourAgo)
        if (telegramSessionCount >= telegramProperties.maxSessionsPerTelegramUserPerHour) {
            afterCommitRunner.run {
                telegramBotService.sendMessage(chatId, messages.tooManyRequests())
            }
            return
        }

        val needsPhone = telegramProperties.requirePhone && !userService.telegramUserHasPhone(telegramUserId)
        // A refused code leaves the session untouched: the user may /start it again later.
        val issued = if (needsPhone) null else issueCode(session, telegramUserId, chatId, withContactButton = false) ?: return

        session.telegramUserId = telegramUserId
        session.telegramUsername = telegramUsername
        session.telegramChatId = chatId

        if (issued == null) {
            session.status = TelegramSessionStatus.PHONE_REQUESTED
            sessionRepository.save(session)
            afterCommitRunner.run {
                telegramBotService.requestContact(chatId, messages.phoneRequest(), messages.phoneButton())
            }
            return
        }

        sendCode(session, issued, chatId, removeKeyboard = false)
    }

    /**
     * The user shared a contact in the bot. A contact message carries no session id, so the
     * session is the sender's latest one waiting for a phone.
     */
    @Transactional
    fun handleWebhookContact(telegramUserId: Long, chatId: Long, contactUserId: Long?, rawPhone: String?) {
        val session = sessionRepository.findFirstByTelegramUserIdAndStatusOrderByCreatedAtDesc(
            telegramUserId, TelegramSessionStatus.PHONE_REQUESTED
        )
        if (session == null) {
            afterCommitRunner.run { telegramBotService.sendMessageRemovingKeyboard(chatId, messages.welcome()) }
            return
        }
        if (session.expiresAt <= Instant.now()) {
            session.status = TelegramSessionStatus.EXPIRED
            sessionRepository.save(session)
            afterCommitRunner.run { telegramBotService.sendMessageRemovingKeyboard(chatId, messages.sessionExpired()) }
            return
        }

        // Only the sender's own contact is verified by Telegram; a forwarded one is anybody's.
        val phone = if (contactUserId == telegramUserId) rawPhone?.let(::toE164OrNull) else null
        if (phone == null) {
            afterCommitRunner.run {
                telegramBotService.requestContact(chatId, messages.phoneRejected(), messages.phoneButton())
            }
            return
        }

        val issued = issueCode(session, telegramUserId, chatId, withContactButton = true) ?: return
        session.phone = phone
        sendCode(session, issued, chatId, removeKeyboard = true)
    }

    /** Any other message. While a phone is awaited the button is offered again. */
    @Transactional(readOnly = true)
    fun handleWebhookText(telegramUserId: Long, chatId: Long) {
        val waiting = sessionRepository.findFirstByTelegramUserIdAndStatusOrderByCreatedAtDesc(
            telegramUserId, TelegramSessionStatus.PHONE_REQUESTED
        )
        afterCommitRunner.run {
            if (waiting != null && waiting.expiresAt > Instant.now()) {
                telegramBotService.requestContact(chatId, messages.phoneRequest(), messages.phoneButton())
            } else {
                telegramBotService.sendMessage(chatId, messages.welcome())
            }
        }
    }

    /**
     * Issues the login code of a webhook-started flow, or tells the user in the bot that no code can
     * be sent now and returns null. The send counts against the limit of the address that opened
     * the session — the webhook's HTTP client is Telegram, shared by every user.
     */
    private fun issueCode(
        session: TelegramAuthSession,
        telegramUserId: Long,
        chatId: Long,
        withContactButton: Boolean
    ): IssuedCode? = try {
        verificationCodeService.createCodeForClient(
            telegramUserId.toString(), VerificationPurpose.TELEGRAM_LOGIN, session.ipAddress
        )
    } catch (e: VerificationCodeService.CodeCooldownException) {
        refuseInBot(chatId, withContactButton)
    } catch (e: RateLimitExceededException) {
        refuseInBot(chatId, withContactButton)
    }

    private fun refuseInBot(chatId: Long, withContactButton: Boolean): IssuedCode? {
        afterCommitRunner.run {
            if (withContactButton) {
                telegramBotService.requestContact(chatId, messages.tooManyRequests(), messages.phoneButton())
            } else {
                telegramBotService.sendMessage(chatId, messages.tooManyRequests())
            }
        }
        return null
    }

    private fun sendCode(session: TelegramAuthSession, issued: IssuedCode, chatId: Long, removeKeyboard: Boolean) {
        session.verificationId = issued.verificationId
        session.codeSentAt = Instant.now()
        session.status = TelegramSessionStatus.CODE_SENT
        sessionRepository.save(session)

        val text = messages.verificationCode(issued.code, telegramProperties.sessionTtlSeconds / 60)
        afterCommitRunner.run {
            if (removeKeyboard) telegramBotService.sendMessageRemovingKeyboard(chatId, text)
            else telegramBotService.sendMessage(chatId, text)
        }
    }

    /** Telegram sends the number without the '+' (and sometimes with it). */
    private fun toE164OrNull(raw: String): String? {
        val trimmed = raw.trim()
        return runCatching { normalizeToE164(if (trimmed.startsWith("+")) trimmed else "+$trimmed") }.getOrNull()
    }

    fun handleWebhookDefault(chatId: Long) {
        telegramBotService.sendMessage(
            chatId,
            messages.welcome()
        )
    }

    fun handleWebhookHelp(chatId: Long) {
        telegramBotService.sendMessage(
            chatId,
            messages.help()
        )
    }

    @Transactional
    fun verifyCode(sessionId: String, code: String): TelegramVerifyResponse {
        val session = sessionRepository.findBySessionId(sessionId)
            ?: return TelegramVerifyResponse(
                verified = false,
                error = "INVALID_SESSION",
                message = "Сессия табылмады."
            )

        if (session.status == TelegramSessionStatus.EXPIRED || session.expiresAt <= Instant.now()) {
            session.status = TelegramSessionStatus.EXPIRED
            sessionRepository.save(session)
            return TelegramVerifyResponse(
                verified = false,
                error = "SESSION_EXPIRED",
                message = "Сессия мерзімі өтіп кетті. Жаңадан бастаңыз."
            )
        }

        if (session.status == TelegramSessionStatus.VERIFIED) {
            return TelegramVerifyResponse(
                verified = false,
                error = "ALREADY_VERIFIED",
                message = "Бұл сессия бұрыннан расталған."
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
                    error = "INVALID_CODE",
                    attemptsLeft = attemptsLeft,
                    message = "Код дұрыс емес. Қайтадан енгізіп көріңіз."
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
        error = "CODE_NOT_SENT",
        message = "Алдымен Telegram ботқа /start жіберіңіз."
    )

    private fun maxAttempts() = TelegramVerifyResponse(
        verified = false,
        error = "MAX_ATTEMPTS",
        message = "Әрекеттер саны таусылды. Жаңа код сұраңыз."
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
        if (!rateLimiter.tryAcquire(
                "telegram-resend:${session.sessionId}",
                telegramProperties.maxResendsPerSession,
                telegramProperties.sessionTtlSeconds
            )
        ) {
            throw IllegalStateException("Resend limit reached for this session. Start a new session.")
        }

        val telegramUserId = requireNotNull(session.telegramUserId)
        // The resend request comes from the user, so the per-client limit is charged to its address.
        val issued = verificationCodeService.createCode(telegramUserId.toString(), VerificationPurpose.TELEGRAM_LOGIN)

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
            message = "Жаңа код Telegram-ға жіберілді"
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
