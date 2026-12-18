package kz.innlab.starter.notification.service

import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.notification.repository.MailHistoryRepository
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/**
 * Abuse controls on tracked mail. The mail API lets a user send mail from the application's own
 * domain, so without a per-user quota and attachment caps a single account can burn the sending
 * reputation or push arbitrarily large payloads through SMTP.
 *
 * Applied by [TrackedMailService.sendEmail], not by the controller, so a call that does not come
 * through HTTP is held to the same limits. Works on [EmailAttachment], never on a web type: the
 * controller converts multipart files before calling the service.
 */
@Component
class MailSendPolicy(
    private val mailHistoryRepository: MailHistoryRepository,
    private val mailProperties: MailProperties
) {

    fun enforceSendAllowed(userId: UUID) {
        val limit = mailProperties.limits.perUserPerHour
        val sentLastHour = mailHistoryRepository.countByUserIdAndCreatedAtAfter(
            userId,
            Instant.now().minusSeconds(3600)
        )
        if (sentLastHour >= limit) {
            throw IllegalStateException("Send limit reached ($limit per hour). Try again later.")
        }
    }

    fun validateAttachments(attachments: List<EmailAttachment>) {
        val limits = mailProperties.limits
        if (attachments.size > limits.maxAttachments) {
            throw IllegalArgumentException("Too many attachments (max ${limits.maxAttachments})")
        }
        var total = 0L
        attachments.forEach { attachment ->
            val size = attachment.bytes.size.toLong()
            if (size > limits.maxAttachmentBytes) {
                throw IllegalArgumentException(
                    "Attachment '${attachment.filename}' exceeds ${limits.maxAttachmentBytes} bytes"
                )
            }
            total += size
        }
        if (total > limits.maxTotalAttachmentBytes) {
            throw IllegalArgumentException("Attachments exceed ${limits.maxTotalAttachmentBytes} bytes in total")
        }
    }
}
