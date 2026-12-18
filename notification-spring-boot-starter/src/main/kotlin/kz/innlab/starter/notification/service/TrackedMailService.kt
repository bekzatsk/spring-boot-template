package kz.innlab.starter.notification.service

import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.notification.model.MailHistory
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.shared.util.maskEmail
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Tracked mail, the same for every [MailTransport]: [sendEmail] saves the `mail_history` row and,
 * after the caller's transaction commits, publishes a [MailJob] to the [MailJobPublisher], whose
 * worker calls [MailDispatcher.dispatch] (retries, outcome on the row). [sendCode] sends a code
 * email once, after commit, without history. [SmtpMailService] and [ExternalMailService] differ
 * only in the transport they pass here.
 *
 * A message the transport cannot carry (attachments over the external service) is refused with
 * [UnsupportedOperationException] on the caller's thread, before anything is saved or sent and
 * before the sender's quota is looked at. Then [sendEmail] applies the [MailSendPolicy] — the
 * per-user hourly quota ([IllegalStateException]) and the attachment caps
 * ([IllegalArgumentException]) — here rather than in the controller, so a direct call cannot skip
 * them.
 */
abstract class TrackedMailService(
    private val mailTransport: MailTransport,
    private val mailHistoryRepository: MailHistoryRepository,
    private val afterCommitRunner: AfterCommitRunner,
    private val verificationEmailMessages: VerificationEmailMessages,
    private val mailJobPublisher: MailJobPublisher,
    private val mailSendPolicy: MailSendPolicy
) : MailService, EmailService {

    private val logger = LoggerFactory.getLogger(javaClass)

    override val supportsAttachments: Boolean get() = mailTransport.supportsAttachments

    /** One attempt on the calling thread, untracked; see [MailTransport.send] for what it throws. */
    override fun send(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ) {
        requireCarried(attachments)
        mailTransport.send(to, subject, textBody, htmlBody, attachments)
    }

    override fun sendEmail(
        userId: UUID,
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ): UUID {
        requireCarried(attachments)
        mailSendPolicy.enforceSendAllowed(userId)
        mailSendPolicy.validateAttachments(attachments)
        val history = MailHistory(userId, to, subject)
        history.textBody = textBody
        history.htmlBody = htmlBody
        history.hasAttachments = attachments.isNotEmpty()
        mailHistoryRepository.save(history)

        // After commit: the job's worker re-reads the history row and must not race an
        // uncommitted insert, and no mail goes out for a transaction that rolls back.
        afterCommitRunner.run {
            mailJobPublisher.publish(MailJob(history.id, to, subject, textBody, htmlBody, attachments))
        }
        return history.id
    }

    override fun sendCode(to: String, code: String, purpose: String) {
        // Callers (registration, password reset) invoke this inside their own transaction; the
        // send is deferred to after commit so it never blocks the transaction, and a provider
        // failure never rolls back the flow that produced the code. Not through MailJobPublisher:
        // a login code is small, urgent and useless once late. Failures are logged, not
        // propagated — the user can request a new code.
        afterCommitRunner.run {
            val email = verificationEmailMessages.compose(purpose, code)
            try {
                mailTransport.send(to, email.subject, email.text, email.html)
                logger.info("{} code email sent to {}", purpose, maskEmail(to))
            } catch (e: Exception) {
                logger.error("Failed to send {} code email to {}: {}", purpose, maskEmail(to), e.message)
            }
        }
    }

    private fun requireCarried(attachments: List<EmailAttachment>) {
        if (attachments.isNotEmpty() && !mailTransport.supportsAttachments) throw attachmentsUnsupported()
    }
}
