package kz.innlab.starter.notification.service

import jakarta.mail.Flags
import jakarta.mail.Message
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.internet.InternetAddress

/**
 * Turns a `jakarta.mail` [Message] into the [MailboxReader] types: the MIME walk only — no
 * connection, no sanitizing. [toEmailMessage] returns the HTML body as the sender wrote it; a
 * [MailboxReader] passes it through [InboundHtmlSanitizer] before returning it.
 */
object MimeMessageParser {

    /** The list entry; reads only the envelope and the flags (plus the structure for attachments). */
    fun toInboxMessage(message: Message): InboxMessage = InboxMessage(
        messageNumber = message.messageNumber,
        subject = message.subject ?: "",
        from = fromAddress(message),
        date = message.sentDate?.toInstant(),
        isRead = message.flags.contains(Flags.Flag.SEEN),
        hasAttachments = hasAttachments(message)
    )

    /** The full message, HTML body unsanitized. */
    fun toEmailMessage(message: Message): EmailMessage {
        val textParts = mutableListOf<String>()
        val htmlParts = mutableListOf<String>()
        val attachments = mutableListOf<AttachmentMeta>()
        extractParts(message, textParts, htmlParts, attachments)

        val toAddresses = message.getRecipients(Message.RecipientType.TO)
            ?.mapNotNull { (it as? InternetAddress)?.address }
            ?: emptyList()

        return EmailMessage(
            messageNumber = message.messageNumber,
            subject = message.subject ?: "",
            from = fromAddress(message),
            to = toAddresses,
            date = message.sentDate?.toInstant(),
            textBody = textParts.joinToString("\n").ifEmpty { null },
            htmlBody = htmlParts.joinToString("\n").ifEmpty { null },
            attachments = attachments,
            isRead = message.flags.contains(Flags.Flag.SEEN)
        )
    }

    fun hasAttachments(part: Part): Boolean {
        if (part.isMimeType("multipart/*")) {
            val mp = part.content as Multipart
            for (i in 0 until mp.count) {
                val bodyPart = mp.getBodyPart(i)
                if (bodyPart.disposition != null) return true
                if (bodyPart.isMimeType("multipart/*") && hasAttachments(bodyPart)) return true
            }
        }
        return false
    }

    private fun fromAddress(message: Message): String =
        (message.from?.firstOrNull() as? InternetAddress)?.address ?: ""

    private fun extractParts(
        part: Part,
        textParts: MutableList<String>,
        htmlParts: MutableList<String>,
        attachments: MutableList<AttachmentMeta>
    ) {
        if (part.isMimeType("multipart/*")) {
            val mp = part.content as Multipart
            for (i in 0 until mp.count) {
                extractParts(mp.getBodyPart(i), textParts, htmlParts, attachments)
            }
        } else if (part.isMimeType("text/plain") && part.disposition == null) {
            textParts.add(part.content as String)
        } else if (part.isMimeType("text/html") && part.disposition == null) {
            htmlParts.add(part.content as String)
        } else if (part.disposition != null) {
            attachments.add(
                AttachmentMeta(
                    filename = part.fileName ?: "unknown",
                    contentType = part.contentType.split(";")[0],
                    size = part.size
                )
            )
        }
    }
}
