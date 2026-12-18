package kz.innlab.starter.notification.service

import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.FetchProfile
import jakarta.mail.Session
import jakarta.mail.Store
import jakarta.mail.search.FlagTerm
import kz.innlab.starter.config.MailProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.Properties

/**
 * The default [MailboxReader]: the inbox of the IMAP account in `app.mail.imap.*`. This class
 * holds the connection only; the MIME walk is [MimeMessageParser], the HTML cleaning
 * [InboundHtmlSanitizer]. The [Session] is built once, on first use; each call opens and closes its
 * own `Store`, so no connection is held between requests.
 */
@Service
class ImapService(private val mailProperties: MailProperties) : MailboxReader {

    companion object {
        private val logger = LoggerFactory.getLogger(ImapService::class.java)
        private const val IMAP_TIMEOUT_MS = "10000"
    }

    private val protocol: String
        get() = if (mailProperties.imap.sslEnabled) "imaps" else "imap"

    private val session: Session by lazy {
        val props = Properties().apply {
            setProperty("mail.$protocol.host", mailProperties.imap.host)
            setProperty("mail.$protocol.port", mailProperties.imap.port.toString())
            // Without timeouts a stalled IMAP server pins a request thread indefinitely.
            setProperty("mail.$protocol.connectiontimeout", IMAP_TIMEOUT_MS)
            setProperty("mail.$protocol.timeout", IMAP_TIMEOUT_MS)
        }
        Session.getInstance(props)
    }

    override fun listInbox(offset: Int, size: Int, unreadOnly: Boolean): InboxPage {
        require(offset >= 0) { "offset must not be negative" }
        return withInbox(readWrite = false) { folder ->
            val messages = if (unreadOnly) {
                folder.search(FlagTerm(Flags(Flags.Flag.SEEN), false))
            } else {
                folder.messages
            }

            val total = messages.size

            // Newest first. Only the requested page is fetched: fetching envelopes for the whole
            // mailbox on every call made each listing as slow as the inbox was large.
            val page = messages.reversed().drop(offset).take(size)
            val fp = FetchProfile()
            fp.add(FetchProfile.Item.ENVELOPE)
            fp.add(FetchProfile.Item.FLAGS)
            folder.fetch(page.toTypedArray(), fp)

            InboxPage(messages = page.map(MimeMessageParser::toInboxMessage), total = total, offset = offset, size = size)
        }
    }

    override fun getMessage(messageNumber: Int): EmailMessage {
        return withInbox(readWrite = false) { folder ->
            val message = MimeMessageParser.toEmailMessage(folder.getMessage(messageNumber))
            message.copy(htmlBody = message.htmlBody?.let(InboundHtmlSanitizer::sanitize))
        }
    }

    override fun markRead(messageNumber: Int) {
        withInbox(readWrite = true) { folder ->
            folder.getMessage(messageNumber).setFlag(Flags.Flag.SEEN, true)
        }
    }

    override fun markUnread(messageNumber: Int) {
        withInbox(readWrite = true) { folder ->
            folder.getMessage(messageNumber).setFlag(Flags.Flag.SEEN, false)
        }
    }

    private fun <T> withInbox(readWrite: Boolean = false, block: (Folder) -> T): T {
        check(mailProperties.imap.host.isNotBlank()) { "IMAP not configured" }

        var store: Store? = null
        var folder: Folder? = null

        try {
            store = session.getStore(protocol)
            store.connect(
                mailProperties.imap.host,
                mailProperties.imap.port,
                mailProperties.imap.username,
                mailProperties.imap.password
            )
            folder = store.getFolder("INBOX")
            folder.open(if (readWrite) Folder.READ_WRITE else Folder.READ_ONLY)
            return block(folder)
        } finally {
            try {
                folder?.close(false)
            } catch (e: Exception) {
                logger.debug("Error closing IMAP folder: {}", e.message)
            }
            try {
                store?.close()
            } catch (e: Exception) {
                logger.debug("Error closing IMAP store: {}", e.message)
            }
        }
    }
}
