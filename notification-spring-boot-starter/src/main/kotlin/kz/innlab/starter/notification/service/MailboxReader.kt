package kz.innlab.starter.notification.service

import java.time.Instant

/**
 * Read access to the application's shared mailbox, behind the admin-only inbox endpoints (`/api/v1/mail/inbox`…)
 * endpoints. [ImapService] is the default (bean `imapService`); declare a bean of this type to
 * read the mailbox through the Gmail API, Microsoft Graph or anything else, and the default steps
 * aside. [MimeMessageParser] turns a `jakarta.mail` message into these types, for an implementation
 * that has one.
 *
 * Message numbers are the mailbox's own (IMAP sequence numbers in the default); an implementation
 * over another API maps its ids onto them. HTML bodies returned by [getMessage] come from outside
 * senders: the inbox endpoint cleans them with [InboundHtmlSanitizer] whatever the reader returns;
 * an implementation called directly should clean them too, as [ImapService] does.
 */
interface MailboxReader {

    /** A page of the inbox, newest first. */
    fun listInbox(offset: Int, size: Int, unreadOnly: Boolean): InboxPage

    fun getMessage(messageNumber: Int): EmailMessage

    fun markRead(messageNumber: Int)

    fun markUnread(messageNumber: Int)
}

data class InboxMessage(
    val messageNumber: Int,
    val subject: String,
    val from: String,
    val date: Instant?,
    val isRead: Boolean,
    val hasAttachments: Boolean
)

data class InboxPage(
    val messages: List<InboxMessage>,
    val total: Int,
    val offset: Int,
    val size: Int
)

data class EmailMessage(
    val messageNumber: Int,
    val subject: String,
    val from: String,
    val to: List<String>,
    val date: Instant?,
    val textBody: String?,
    val htmlBody: String?,
    val attachments: List<AttachmentMeta>,
    val isRead: Boolean
)

data class AttachmentMeta(
    val filename: String,
    val contentType: String,
    val size: Int
)
