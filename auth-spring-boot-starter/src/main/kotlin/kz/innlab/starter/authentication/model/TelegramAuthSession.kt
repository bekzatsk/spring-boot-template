package kz.innlab.starter.authentication.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import kz.innlab.starter.shared.model.BaseEntity
import org.hibernate.annotations.CreationTimestamp
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "telegram_auth_sessions", schema = "auth")
class TelegramAuthSession(
    @Column(name = "session_id", nullable = false, unique = true)
    val sessionId: String,

    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant
) : BaseEntity() {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: TelegramSessionStatus = TelegramSessionStatus.PENDING

    /**
     * The session's current code in VerificationCodeService (purpose TELEGRAM_LOGIN). The code,
     * its attempt counter and its expiry live there, like every other one-time code.
     */
    @Column(name = "verification_id")
    var verificationId: UUID? = null

    /** When the current code was sent; the per-session resend cooldown counts from here. */
    @Column(name = "code_sent_at")
    var codeSentAt: Instant? = null

    /**
     * Codes resent in this session, against `max-resends-per-session`. In the database so the cap
     * holds across instances and restarts; raised only once a code was actually issued.
     */
    @Column(name = "resend_count", nullable = false)
    var resendCount: Int = 0

    @Column(name = "telegram_user_id")
    var telegramUserId: Long? = null

    @Column(name = "telegram_username")
    var telegramUsername: String? = null

    @Column(name = "telegram_chat_id")
    var telegramChatId: Long? = null

    /** E.164 number the user shared in the bot; set only when the phone is required. */
    @Column(name = "phone")
    var phone: String? = null

    @Column(name = "ip_address")
    var ipAddress: String? = null

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant? = null

    @Column(name = "verified_at")
    var verifiedAt: Instant? = null
}
