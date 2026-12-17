package kz.innlab.starter.autoconfigure

import kz.innlab.starter.AuthAutoConfiguration
import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.DefaultVerificationEmailMessages
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmtpEmailService
import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.service.NoOpDeviceRegistrationRevoker
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.mail.javamail.JavaMailSender

/**
 * Default implementations of the ports the core (authentication, user) needs, so it runs without
 * the notification module.
 *
 * A separate auto-configuration ordered after [AuthAutoConfiguration] on purpose:
 * `@ConditionalOnMissingBean` sees only the beans registered before it, and the real
 * implementations (`deviceTokenService`, `smtpMailService`, `externalMailService`) come from
 * configurations [AuthAutoConfiguration] imports — and, once notification is its own artifact,
 * from an auto-configuration that must run before this one. Declared in one of the core's own
 * configurations, a default would be registered next to the real bean and break injection with two
 * candidates. Being an `@AutoConfiguration` listed in `AutoConfiguration.imports` also keeps it out
 * of a component scan of `kz.innlab.starter`, which would process it in file order instead.
 */
@AutoConfiguration(after = [AuthAutoConfiguration::class])
class CoreDefaultsAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(VerificationEmailMessages::class)
    fun verificationEmailMessages(): VerificationEmailMessages = DefaultVerificationEmailMessages()

    /**
     * Member classes are processed before the enclosing class's @Bean methods, so smtpEmailService
     * is registered — or not — before consoleEmailService checks for an [EmailService]. A nested
     * class keeps [JavaMailSender] out of the outer class's method signatures.
     *
     * Not annotated @Configuration: its @Bean method alone makes it a member configuration, and a
     * stereotype would let a component scan of `kz.innlab.starter` register it out of order.
     */
    @ConditionalOnClass(JavaMailSender::class)
    class SmtpEmailConfiguration {

        @Bean
        @ConditionalOnProperty(name = ["app.mail.enabled"], havingValue = "true")
        @ConditionalOnMissingBean(EmailService::class)
        fun smtpEmailService(
            javaMailSender: JavaMailSender,
            mailProperties: MailProperties,
            afterCommitRunner: AfterCommitRunner,
            verificationEmailMessages: VerificationEmailMessages
        ): SmtpEmailService =
            SmtpEmailService(javaMailSender, mailProperties, afterCommitRunner, verificationEmailMessages)
    }

    @Bean
    @ConditionalOnMissingBean(EmailService::class)
    fun consoleEmailService(): ConsoleEmailService = ConsoleEmailService()

    @Bean
    @ConditionalOnMissingBean(DeviceRegistrationRevoker::class)
    fun noOpDeviceRegistrationRevoker(): NoOpDeviceRegistrationRevoker = NoOpDeviceRegistrationRevoker()
}
