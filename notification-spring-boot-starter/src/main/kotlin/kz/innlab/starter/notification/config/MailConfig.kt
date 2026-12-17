package kz.innlab.starter.notification.config

import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.notification.service.ConsoleMailService
import kz.innlab.starter.notification.service.ExternalMailService
import kz.innlab.starter.notification.service.MailDispatcher
import kz.innlab.starter.notification.service.AsyncMailJobPublisher
import kz.innlab.starter.notification.service.MailJobPublisher
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.SmtpMailService
import kz.innlab.starter.shared.transaction.AfterCommitRunner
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
 * keep serving [MailService].
 */
@Configuration
class MailConfig {

    // --- External mail service (HTTP API) ---

    @Bean
    @Fallback
    @ConditionalOnProperty(name = ["app.mail.external.base-url"], matchIfMissing = false)
    fun externalMailService(
        mailProperties: MailProperties,
        mailHistoryRepository: MailHistoryRepository,
        afterCommitRunner: AfterCommitRunner,
        verificationEmailMessages: VerificationEmailMessages
    ): ExternalMailService =
        ExternalMailService(mailProperties, mailHistoryRepository, afterCommitRunner, verificationEmailMessages)

    // --- Direct SMTP (only when external is not configured) ---

    @Bean
    @ConditionalOnMissingBean(MailService::class)
    @ConditionalOnProperty(name = ["app.mail.enabled"], havingValue = "true")
    fun mailDispatcher(
        javaMailSender: JavaMailSender,
        mailHistoryRepository: MailHistoryRepository,
        mailProperties: MailProperties
    ): MailDispatcher = MailDispatcher(javaMailSender, mailHistoryRepository, mailProperties)

    /**
     * In-process tracked-mail delivery. Declare a [MailJobPublisher] bean to queue mail in a broker
     * instead. Declared between mailDispatcher and smtpMailService on purpose: like mailDispatcher
     * it exists only while no MailService does, and the next method registers one.
     */
    @Bean
    @ConditionalOnMissingBean(MailJobPublisher::class, MailService::class)
    @ConditionalOnProperty(name = ["app.mail.enabled"], havingValue = "true")
    fun mailJobPublisher(mailDispatcher: MailDispatcher): MailJobPublisher = AsyncMailJobPublisher(mailDispatcher)

    @Bean
    @Fallback
    @ConditionalOnMissingBean(MailService::class)
    @ConditionalOnProperty(name = ["app.mail.enabled"], havingValue = "true")
    fun smtpMailService(
        mailProperties: MailProperties,
        mailHistoryRepository: MailHistoryRepository,
        mailDispatcher: MailDispatcher,
        afterCommitRunner: AfterCommitRunner,
        verificationEmailMessages: VerificationEmailMessages,
        mailJobPublisher: MailJobPublisher
    ): SmtpMailService = SmtpMailService(
        mailProperties, mailHistoryRepository, mailDispatcher, afterCommitRunner, verificationEmailMessages,
        mailJobPublisher
    )

    // --- Fallback (console logging) ---
    // The EmailService defaults (smtpEmailService, consoleEmailService), VerificationEmailMessages
    // and javaMailSender live in the core's CoreDefaultsAutoConfiguration, which runs after this
    // module: a single-interface EmailService bean, so mocking EmailService in tests never shadows
    // the MailService bean.

    @Bean
    @ConditionalOnMissingBean(MailService::class)
    fun consoleMailService(): ConsoleMailService = ConsoleMailService()
}
