package kz.innlab.starter.notification.service

import kz.innlab.starter.authentication.service.DefaultVerificationEmailMessages
import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.shared.transaction.AfterCommitRunner

/** Tracked mail over SMTP; all behaviour is in [TrackedMailService]. */
class SmtpMailService(
    smtpMailTransport: SmtpMailTransport,
    mailHistoryRepository: MailHistoryRepository,
    afterCommitRunner: AfterCommitRunner,
    mailJobPublisher: MailJobPublisher,
    mailSendPolicy: MailSendPolicy,
    verificationEmailMessages: VerificationEmailMessages = DefaultVerificationEmailMessages()
) : TrackedMailService(
    smtpMailTransport, mailHistoryRepository, afterCommitRunner, verificationEmailMessages, mailJobPublisher, mailSendPolicy
)
