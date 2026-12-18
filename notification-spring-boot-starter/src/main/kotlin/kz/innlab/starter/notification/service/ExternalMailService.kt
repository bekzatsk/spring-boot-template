package kz.innlab.starter.notification.service

import kz.innlab.starter.authentication.service.DefaultVerificationEmailMessages
import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.shared.transaction.AfterCommitRunner

/**
 * Tracked mail over the external HTTP mail service (`app.mail.external.*`); all behaviour is in
 * [TrackedMailService]. The service takes no attachments: a message with any is refused with
 * [UnsupportedOperationException]. A late answer is [MailOutcomeUnknownException], never retried.
 */
class ExternalMailService(
    externalMailTransport: ExternalMailTransport,
    mailHistoryRepository: MailHistoryRepository,
    afterCommitRunner: AfterCommitRunner,
    mailJobPublisher: MailJobPublisher,
    mailSendPolicy: MailSendPolicy,
    verificationEmailMessages: VerificationEmailMessages = DefaultVerificationEmailMessages()
) : TrackedMailService(
    externalMailTransport, mailHistoryRepository, afterCommitRunner, verificationEmailMessages, mailJobPublisher, mailSendPolicy
)
