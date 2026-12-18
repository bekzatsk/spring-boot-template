package kz.innlab.starter.notification.service

import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.shared.util.maskEmail
import org.slf4j.LoggerFactory
import org.springframework.core.io.ByteArrayResource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.web.client.RestClient
import java.net.SocketTimeoutException

/**
 * One attempt to deliver one email, on the calling thread. No history, no retries, no deferral:
 * [TrackedMailService] and [MailDispatcher] add those, the same way for every transport.
 *
 * Throws when the attempt failed, [MailOutcomeUnknownException] when the email may have gone out
 * (retrying it could deliver it twice), and [UnsupportedOperationException] for a message the
 * transport cannot carry (attachments where [supportsAttachments] is false).
 */
interface MailTransport {

    /** False when attachments cannot be delivered; such messages are refused, never sent without them. */
    val supportsAttachments: Boolean get() = true

    fun send(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment> = emptyList()
    )
}

/** The message as given, HTML part and attachments included, over the starter's `javaMailSender`. */
open class SmtpMailTransport(
    private val javaMailSender: JavaMailSender,
    private val mailProperties: MailProperties
) : MailTransport {

    override fun send(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ) {
        val message = javaMailSender.createMimeMessage()
        val helper = MimeMessageHelper(message, attachments.isNotEmpty() || (htmlBody != null && textBody != null), "UTF-8")
        helper.setFrom(mailProperties.smtp.from)
        helper.setTo(to)
        helper.setSubject(subject)
        when {
            htmlBody != null && textBody != null -> helper.setText(textBody, htmlBody)
            htmlBody != null -> helper.setText(htmlBody, true)
            else -> helper.setText(textBody ?: "")
        }
        attachments.forEach { att ->
            helper.addAttachment(att.filename, ByteArrayResource(att.bytes), att.contentType)
        }
        javaMailSender.send(message)
    }
}

/**
 * `POST /send` of the external mail service (`app.mail.external.*`, see MAIL_API_README.md). Its API
 * takes no attachments, so a message with any is refused rather than sent without them.
 */
open class ExternalMailTransport(
    private val mailProperties: MailProperties
) : MailTransport {

    private val logger = LoggerFactory.getLogger(ExternalMailTransport::class.java)

    // Bounded: without timeouts a stalled provider held the sending thread indefinitely.
    private val restClient = RestClient.builder()
        .requestFactory(SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(mailProperties.external.connectTimeout)
            setReadTimeout(mailProperties.external.readTimeout)
        })
        .baseUrl(mailProperties.external.baseUrl)
        .defaultHeader("X-Api-Key", mailProperties.external.masterKey)
        .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
        .build()

    override val supportsAttachments: Boolean get() = false

    /**
     * Throws [MailOutcomeUnknownException] when the request reached the service but no answer
     * came back in time: the service may well have sent the email, so this is not a failure.
     */
    override fun send(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?,
        attachments: List<EmailAttachment>
    ) {
        if (attachments.isNotEmpty()) throw attachmentsUnsupported()
        val body = buildRequestBody(to, subject, textBody, htmlBody)
        try {
            restClient.post()
                .uri("/send")
                .body(body)
                .retrieve()
                .toBodilessEntity()
            logger.info("Email sent via external service to {}", maskEmail(to))
        } catch (e: Exception) {
            if (isReadTimeout(e)) {
                logger.warn(
                    "External mail service did not answer within {} for {}; the email may have been sent",
                    mailProperties.external.readTimeout, maskEmail(to)
                )
                throw MailOutcomeUnknownException(e)
            }
            logger.error("External mail service error for {}: {}", maskEmail(to), e.message)
            throw e
        }
    }

    private fun isReadTimeout(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.take(10).any {
            it is SocketTimeoutException && it.message?.contains("connect", ignoreCase = true) != true
        }

    private fun buildRequestBody(
        to: String,
        subject: String,
        textBody: String?,
        htmlBody: String?
    ): Map<String, Any?> = buildMap {
        put("to", to)
        put("subject", subject)
        put("body", htmlBody ?: textBody ?: "")
        if (htmlBody != null) put("isHtml", true)
    }
}

internal fun attachmentsUnsupported() = UnsupportedOperationException(
    "The external mail service (app.mail.external) does not accept attachments; " +
        "send this email over SMTP (app.mail.enabled=true without app.mail.external.base-url) or without attachments"
)

/** The mail service was reached but did not answer in time; the email may have been sent. */
class MailOutcomeUnknownException(cause: Throwable) :
    RuntimeException("Mail service did not answer in time; delivery is unknown", cause)
