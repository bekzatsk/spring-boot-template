package kz.innlab.starter.authentication.service

import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.mail.MailSendException
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSenderImpl

/**
 * SMTP servers echo the recipient in their rejections ("550 5.1.1 <user@host>: Recipient address
 * rejected"). A failed code email must not put that address into the log unmasked.
 */
@ExtendWith(OutputCaptureExtension::class)
class SmtpEmailServiceLoggingTest {

    private val rejectingSender = object : JavaMailSenderImpl() {
        private fun reject(): Nothing =
            throw MailSendException("550 5.1.1 <victim.person@example.org>: Recipient address rejected")

        override fun send(simpleMessage: SimpleMailMessage) = reject()
        override fun send(vararg simpleMessages: SimpleMailMessage) = reject()
    }

    private val plainTextMessages = object : VerificationEmailMessages {
        override fun compose(purpose: String, code: String) = VerificationEmail("Code", "Code: $code")
    }

    @Test
    fun `a rejected send does not log the recipient address or the code`(output: CapturedOutput) {
        val service = SmtpEmailService(rejectingSender, MailProperties(), AfterCommitRunner(), plainTextMessages)

        service.sendCode("victim.person@example.org", "573920", "EMAIL_LOGIN")

        assertThat(output.all).contains("Failed to send EMAIL_LOGIN code email")
        assertThat(output.all).doesNotContain("victim.person@example.org")
        assertThat(output.all).doesNotContain("573920")
    }
}
