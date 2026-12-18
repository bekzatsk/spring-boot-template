package kz.innlab.starter.notification.service

import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.notification.model.MailHistory
import kz.innlab.starter.notification.model.MailStatus
import kz.innlab.starter.notification.repository.MailHistoryRepository
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Delivers tracked mail over its [MailTransport] — SMTP or the external HTTP service — with the
 * retries of `app.mail.retry.*`, and records the outcome on the `mail_history` row. The one place
 * that retries mail, whichever transport carries it.
 */
open class MailDispatcher(
    private val mailTransport: MailTransport,
    private val mailHistoryRepository: MailHistoryRepository,
    private val mailProperties: MailProperties
) {

    companion object {
        private val logger = LoggerFactory.getLogger(MailDispatcher::class.java)
    }

    /**
     * Sends [job] with retries and records the outcome. Synchronous: call it from a
     * [MailJobPublisher]'s worker, such as a broker listener; the default publisher already runs
     * it off the request thread.
     */
    open fun dispatch(job: MailJob) =
        dispatchEmail(job.historyId, job.to, job.subject, job.textBody, job.htmlBody, job.attachments)

    // Deliberately NOT @Transactional: send attempts and retry sleeps must never pin a DB
    // connection to an open transaction. Each repository save below runs in its own short
    // transaction; a failing mail server then degrades mail delivery, not the DB pool.
    open fun dispatchEmail(
        historyId: UUID,
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ) {
        // Runs on another thread long after the caller returned: the history row may be gone
        // (purged, or the owning request rolled back). Nothing to report status against, and an
        // exception here would only surface in the async handler's log.
        var history = mailHistoryRepository.findById(historyId).orElse(null)
        if (history == null) {
            logger.warn("Mail history {} disappeared before dispatch; skipping", historyId)
            return
        }

        val maxAttempts = mailProperties.retry.maxAttempts
        for (attempt in 1..maxAttempts) {
            history.attempts = attempt
            try {
                send(to, subject, textBody, htmlBody, attachments)
                history.status = MailStatus.SENT
                history = saveQuietly(history)
                return
            } catch (e: MailOutcomeUnknownException) {
                // The service may have sent it: another attempt could deliver the email twice.
                // Neither SENT nor FAILED is known, so the row stays PENDING.
                logger.warn("Email {} may have been sent; not retrying", historyId)
                history = saveQuietly(history)
                return
            } catch (e: UnsupportedOperationException) {
                // The transport can never carry this message; retrying changes nothing.
                logger.error("Email {} cannot be sent: {}", historyId, e.message)
                history.status = MailStatus.FAILED
                history = saveQuietly(history)
                return
            } catch (e: Exception) {
                logger.warn("Email dispatch attempt {}/{} failed for {}: {}", attempt, maxAttempts, historyId, e.message)
                history = saveQuietly(history)
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(mailProperties.retry.delayMs)
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }

        logger.error("Email dispatch failed after {} attempts for {}", history.attempts, historyId)
        history.status = MailStatus.FAILED
        history = saveQuietly(history)
    }

    // Returns the saved copy: MailHistory is @Version-ed and save() merges a detached row into a
    // new instance with the next version. Saving the old instance again failed the version check,
    // so after a failed attempt neither SENT nor FAILED reached the database.
    private fun saveQuietly(history: MailHistory): MailHistory =
        try {
            mailHistoryRepository.save(history)
        } catch (e: Exception) {
            logger.warn("Could not record mail status for {}: {}", history.id, e.message)
            history
        }

    /** One attempt, on the calling thread, over the transport: the full message, HTML and attachments included. */
    open fun send(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ) = mailTransport.send(to, subject, textBody, htmlBody, attachments)
}
