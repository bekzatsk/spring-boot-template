package kz.innlab.starter.notification.service

import kz.innlab.starter.config.AsyncConfig
import org.springframework.scheduling.annotation.Async
import java.util.UUID

/**
 * One tracked email to deliver over the configured [MailTransport] (SMTP or the external service):
 * what [MailDispatcher.dispatch] needs to send it and record the outcome on its `mail_history` row.
 *
 * [attachments] carry their bytes. Kafka refuses messages over about 1 MB by default, and RabbitMQ
 * slows down with large ones: a broker publisher for mail with big attachments should store the
 * bytes elsewhere (object storage) and send a reference instead.
 */
data class MailJob(
    val historyId: UUID,
    val to: String,
    val subject: String,
    val textBody: String? = null,
    val htmlBody: String? = null,
    val attachments: List<EmailAttachment> = emptyList()
)

/**
 * Port between accepting a tracked email and sending it. [SmtpMailService] and [ExternalMailService]
 * (both [TrackedMailService]) save the history row, then publish a [MailJob] here after the
 * transaction commits.
 *
 * The default, [AsyncMailJobPublisher], sends on the starter's bounded executor in this process,
 * retrying per `app.mail.retry.*`. Declare a bean of this type to queue mail in a message broker
 * instead; its listener calls [MailDispatcher.dispatch]. Sending code emails (`sendCode`) does not
 * go through here: a login code is small, urgent and useless once late.
 */
fun interface MailJobPublisher {
    fun publish(job: MailJob)
}

/** In-process default: dispatches on the starter's bounded executor (`authStarterTaskExecutor`). */
// Open, not @Component: @Async needs a subclass proxy, and a stereotype would let a package scan
// register it where its dispatcher does not exist (no mail transport, say). Registered by the auto-configuration.
open class AsyncMailJobPublisher(
    private val mailDispatcher: MailDispatcher
) : MailJobPublisher {

    @Async(AsyncConfig.STARTER_EXECUTOR)
    override fun publish(job: MailJob) {
        mailDispatcher.dispatch(job)
    }
}
