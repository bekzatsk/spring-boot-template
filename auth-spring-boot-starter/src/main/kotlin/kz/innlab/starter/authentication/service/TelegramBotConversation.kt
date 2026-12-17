package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.IssuedCode
import kz.innlab.starter.authentication.model.TelegramAuthSession
import kz.innlab.starter.authentication.model.TelegramSessionStatus
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.shared.ratelimit.RateLimitExceededException
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.shared.util.toE164OrNull
import kz.innlab.starter.user.service.UserService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * The login bot's side of the dialog: what happens when a user sends `/start <session>`, shares a
 * contact or writes anything else. Only `TelegramWebhookController` calls it. It moves a session
 * opened by [TelegramAuthService.initSession] to CODE_SENT (or PHONE_REQUESTED first); checking the
 * code and issuing tokens stay in [TelegramAuthService].
 *
 * Declare a bean named `telegramBotConversation` to change the dialog.
 */
@Service
@ConditionalOnProperty(name = ["app.auth.telegram.enabled"], havingValue = "true")
class TelegramBotConversation(
    private val sessionRepository: TelegramAuthSessionRepository,
    private val telegramBotService: TelegramBotService,
    private val userService: UserService,
    private val verificationCodeService: VerificationCodeService,
    private val afterCommitRunner: AfterCommitRunner,
    private val messages: TelegramBotMessages,
    private val telegramProperties: TelegramAuthProperties
) {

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

    /** `/start` without a session id. */
    fun handleWebhookDefault(chatId: Long) {
        telegramBotService.sendMessage(chatId, messages.welcome())
    }

    fun handleWebhookHelp(chatId: Long) {
        telegramBotService.sendMessage(chatId, messages.help())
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
}
