package kz.innlab.starter.notification.config

import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.notification.service.ConsoleMailService
import kz.innlab.starter.notification.service.ExternalMailService
import kz.innlab.starter.notification.service.ExternalMailTransport
import kz.innlab.starter.notification.service.MailDispatcher
import kz.innlab.starter.notification.service.MailTransport
import kz.innlab.starter.notification.service.SmtpMailTransport
import kz.innlab.starter.notification.service.AsyncMailJobPublisher
import kz.innlab.starter.notification.service.MailJobPublisher
import kz.innlab.starter.notification.service.MailSendPolicy
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.SmtpMailService
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Fallback
import org.springframework.mail.javamail.JavaMailSender

/**
 * The notification module's mail services. [MailProperties] (`app.mail.*`) and the
 * `javaMailSender` bean belong to the core, whose `SmtpEmailService` needs them without this
 * module.
 *
 * [SmtpMailService] and [ExternalMailService] also implement the core's `EmailService`. They are
 * `@Fallback` for it: a consumer's own `EmailService` bean takes the verification codes, and these
 * keep serving [MailService]. Both are [kz.innlab.starter.notification.service.TrackedMailService]
 * over a different [MailTransport]: history, deferral after commit, [MailJobPublisher] and the
 * dispatcher's retries are the same for SMTP and HTTP.
 */
@Configuration
class MailConfig {

    // Declaration order matters: each condition sees only the beans declared above it.
    // Transports first (external wins over SMTP), then the dispatcher and publisher that serve
    // whichever transport exists, then the services.

    // --- Transports: one attempt over the external HTTP service or SMTP ---

    @Bean
    @ConditionalOnProperty(name = ["app.mail.external.base-url"], matchIfMissing = false)
    fun externalMailTransport(mailProperties: MailProperties): ExternalMailTransport =
        ExternalMailTransport(mailProperties)

    @Bean
    @ConditionalOnMissingBean(MailService::class, MailTransport::class)
    @ConditionalOnProperty(name = ["app.mail.enabled"], havingValue = "true")
    fun smtpMailTransport(javaMailSender: JavaMailSender, mailProperties: MailProperties): SmtpMailTransport =
        SmtpMailTransport(javaMailSender, mailProperties)

    // --- Tracked delivery: retries and history, for either transport ---

    @Bean
    @ConditionalOnBean(MailTransport::class)
    fun mailDispatcher(
        mailTransport: MailTransport,
        mailHistoryRepository: MailHistoryRepository,
        mailProperties: MailProperties
    ): MailDispatcher = MailDispatcher(mailTransport, mailHistoryRepository, mailProperties)

    /**
     * In-process tracked-mail delivery, over SMTP or the external service alike. Declare a
     * [MailJobPublisher] bean to queue mail in a broker instead; its listener calls
     * [MailDispatcher.dispatch].
     */
    @Bean
    @ConditionalOnMissingBean(MailJobPublisher::class)
    @ConditionalOnBean(MailDispatcher::class)
    fun mailJobPublisher(mailDispatcher: MailDispatcher): MailJobPublisher = AsyncMailJobPublisher(mailDispatcher)

    // --- Services ---

    @Bean
    @Fallback
    @ConditionalOnBean(ExternalMailTransport::class)
    fun externalMailService(
        externalMailTransport: ExternalMailTransport,
        mailHistoryRepository: MailHistoryRepository,
        afterCommitRunner: AfterCommitRunner,
        verificationEmailMessages: VerificationEmailMessages,
        mailJobPublisher: MailJobPublisher,
        mailSendPolicy: MailSendPolicy
    ): ExternalMailService = ExternalMailService(
        externalMailTransport, mailHistoryRepository, afterCommitRunner, mailJobPublisher, mailSendPolicy,
        verificationEmailMessages
    )

    @Bean
    @Fallback
    @ConditionalOnMissingBean(MailService::class)
    @ConditionalOnBean(SmtpMailTransport::class)
    fun smtpMailService(
        smtpMailTransport: SmtpMailTransport,
        mailHistoryRepository: MailHistoryRepository,
        afterCommitRunner: AfterCommitRunner,
        verificationEmailMessages: VerificationEmailMessages,
        mailJobPublisher: MailJobPublisher,
        mailSendPolicy: MailSendPolicy
    ): SmtpMailService = SmtpMailService(
        smtpMailTransport, mailHistoryRepository, afterCommitRunner, mailJobPublisher, mailSendPolicy,
        verificationEmailMessages
    )

    // --- Fallback (console logging) ---
    // The EmailService defaults (smtpEmailService, consoleEmailService), VerificationEmailMessages
    // and javaMailSender live in the core's CoreDefaultsAutoConfiguration, which runs after this
    // module: a single-interface EmailService bean, so mocking EmailService in tests never shadows
    // the MailService bean.

    @Bean
    @ConditionalOnMissingBean(MailService::class)
    fun consoleMailService(mailSendPolicy: MailSendPolicy): ConsoleMailService = ConsoleMailService(mailSendPolicy)
}
