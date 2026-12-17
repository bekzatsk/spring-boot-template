package kz.innlab.starter.authentication.service

import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.shared.util.maskEmail
import org.slf4j.LoggerFactory
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper

/**
 * Sends one-time-code emails straight over SMTP, for an application without the notification
 * module. Implements only [EmailService]: no `mail_history`, no general-purpose mail.
 *
 * Sends at once: [CodeDispatcher] already calls it after commit (see the [EmailService] contract).
 * Failures are logged here with the address masked, not propagated — the user can request another
 * code.
 */
class SmtpEmailService(
    private val javaMailSender: JavaMailSender,
    private val mailProperties: MailProperties,
    private val verificationEmailMessages: VerificationEmailMessages
) : EmailService {

    companion object {
        private val logger = LoggerFactory.getLogger(SmtpEmailService::class.java)
    }

    override fun sendCode(to: String, code: String, purpose: String) {
        val email = verificationEmailMessages.compose(purpose, code)
        try {
            send(to, email)
            logger.info("{} code email sent over SMTP to {}", purpose, maskEmail(to))
        } catch (e: Exception) {
            // Only the exception type: SMTP servers echo the recipient in their replies
            // ("550 <user@host>: Recipient address rejected"), and the message and stack
            // trace would put the unmasked address into the log.
            logger.error("Failed to send {} code email to {}: {}", purpose, maskEmail(to), e.javaClass.name)
        }
    }

    private fun send(to: String, email: VerificationEmail) {
        if (email.html == null) {
            val message = SimpleMailMessage()
            message.from = mailProperties.smtp.from
            message.setTo(to)
            message.subject = email.subject
            message.text = email.text
            javaMailSender.send(message)
            return
        }
        val message = javaMailSender.createMimeMessage()
        val helper = MimeMessageHelper(message, true, "UTF-8")
        helper.setFrom(mailProperties.smtp.from)
        helper.setTo(to)
        helper.setSubject(email.subject)
        helper.setText(email.text, email.html)
        javaMailSender.send(message)
    }
}
