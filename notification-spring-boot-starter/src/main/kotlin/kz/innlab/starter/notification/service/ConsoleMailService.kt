package kz.innlab.starter.notification.service

import kz.innlab.starter.shared.util.maskEmail
import com.github.f4b6a3.uuid.UuidCreator
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Logs mail instead of sending it. [sendEmail] still applies the [MailSendPolicy] (quota and
 * attachment caps), so the mail API refuses the same requests with or without a real mail service.
 * Without a policy (built by hand with no argument) nothing is checked.
 */
class ConsoleMailService(
    private val mailSendPolicy: MailSendPolicy? = null
) : MailService {

    companion object {
        private val logger = LoggerFactory.getLogger(ConsoleMailService::class.java)
    }

    override fun send(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ) {
        logger.info("[MAIL] Sending email to {}, subject: {}, hasAttachments: {}", maskEmail(to), subject, attachments.isNotEmpty())
    }

    override fun sendEmail(
        userId: UUID,
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ): UUID {
        mailSendPolicy?.enforceSendAllowed(userId)
        mailSendPolicy?.validateAttachments(attachments)
        logger.info("[MAIL] Sending tracked email to {}, subject: {}, hasAttachments: {}", maskEmail(to), subject, attachments.isNotEmpty())
        return UuidCreator.getTimeOrderedEpoch()
    }

}
