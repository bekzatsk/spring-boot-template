package kz.innlab.starter.notification.service

import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.Properties

class MimeMessageParserTest {

    private fun message(): MimeMessage {
        val message = MimeMessage(Session.getInstance(Properties()))
        message.setFrom(InternetAddress("sender@example.com"))
        message.setRecipients(Message.RecipientType.TO, "a@example.com, b@example.com")
        message.subject = "Hello"

        val alternative = MimeMultipart("alternative").apply {
            addBodyPart(MimeBodyPart().apply { setText("plain body", "UTF-8") })
            addBodyPart(MimeBodyPart().apply {
                setContent("<p onclick=\"x()\">html body</p><script>alert(1)</script>", "text/html; charset=UTF-8")
            })
        }
        val mixed = MimeMultipart("mixed").apply {
            addBodyPart(MimeBodyPart().apply { setContent(alternative) })
            addBodyPart(MimeBodyPart().apply {
                setContent("attached", "text/plain")
                fileName = "notes.txt"
                disposition = MimeBodyPart.ATTACHMENT
            })
        }
        message.setContent(mixed)
        message.saveChanges()
        // Round trip through bytes, as a message read from a mailbox would arrive.
        val bytes = java.io.ByteArrayOutputStream().also { message.writeTo(it) }.toByteArray()
        return MimeMessage(Session.getInstance(Properties()), bytes.inputStream())
    }

    @Test
    fun `full message carries text, raw html, recipients and attachment metadata`() {
        val parsed = MimeMessageParser.toEmailMessage(message())

        assertThat(parsed.subject).isEqualTo("Hello")
        assertThat(parsed.from).isEqualTo("sender@example.com")
        assertThat(parsed.to).containsExactly("a@example.com", "b@example.com")
        assertThat(parsed.textBody).isEqualTo("plain body")
        // Parsing does not sanitize: that is the reader's step.
        assertThat(parsed.htmlBody).contains("<script>")
        assertThat(parsed.attachments.map { it.filename to it.contentType })
            .containsExactly("notes.txt" to "text/plain")
    }

    @Test
    fun `inbox entry reports the attachment`() {
        val entry = MimeMessageParser.toInboxMessage(message())

        assertThat(entry.subject).isEqualTo("Hello")
        assertThat(entry.from).isEqualTo("sender@example.com")
        assertThat(entry.hasAttachments).isTrue()
        assertThat(entry.isRead).isFalse()
    }

    @Test
    fun `sanitizer strips scripts, handlers and images`() {
        val clean = InboundHtmlSanitizer.sanitize(
            "<p onclick=\"x()\">hi</p><script>alert(1)</script><img src=\"https://t.example/p.gif\">"
        )

        assertThat(clean).contains("<p>hi</p>")
        assertThat(clean).doesNotContain("script", "onclick", "img")
    }
}
