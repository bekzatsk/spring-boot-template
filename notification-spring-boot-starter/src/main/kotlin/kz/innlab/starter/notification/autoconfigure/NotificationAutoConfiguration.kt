package kz.innlab.starter.notification.autoconfigure

import kz.innlab.starter.AuthAutoConfiguration
import kz.innlab.starter.autoconfigure.CoreDefaultsAutoConfiguration
import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.notification.controller.DeviceTokenController
import kz.innlab.starter.notification.controller.MailController
import kz.innlab.starter.notification.controller.NotificationPreferenceController
import kz.innlab.starter.notification.controller.PushSendController
import kz.innlab.starter.notification.controller.TopicAdminController
import kz.innlab.starter.notification.config.DeviceTokenProperties
import kz.innlab.starter.notification.config.FirebaseConfig
import kz.innlab.starter.notification.config.MailConfig
import kz.innlab.starter.notification.config.NotificationConfig
import kz.innlab.starter.notification.config.NotificationFlywayConfig
import kz.innlab.starter.notification.repository.DeviceTokenRepository
import kz.innlab.starter.notification.security.NotificationAuthorizationRules
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.notification.repository.NotificationHistoryRepository
import kz.innlab.starter.notification.repository.NotificationPreferenceRepository
import kz.innlab.starter.notification.repository.NotificationTopicRepository
import kz.innlab.starter.notification.service.DeviceTokenService
import kz.innlab.starter.notification.service.ImapService
import kz.innlab.starter.notification.service.MailHistoryService
import kz.innlab.starter.notification.service.MailSendPolicy
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.MailboxReader
import kz.innlab.starter.notification.service.NotificationDispatcher
import kz.innlab.starter.notification.service.NotificationPreferenceService
import kz.innlab.starter.notification.service.NotificationService
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.notification.service.AsyncPushJobPublisher
import kz.innlab.starter.notification.service.PushJobPublisher
import kz.innlab.starter.notification.service.TopicService
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Fallback
import org.springframework.context.annotation.Import

/**
 * The notification module: push notifications, topics, preferences and the mail-facing services,
 * with the module's admin-only URL rules and its production guard.
 *
 * An auto-configuration of its own, registered in `AutoConfiguration.imports`; the core
 * ([AuthAutoConfiguration]) knows nothing about it. Ordered after the core, whose beans it uses
 * (`MailProperties`, `AfterCommitRunner`, `VerificationEmailMessages`), and before
 * [CoreDefaultsAutoConfiguration]: `@ConditionalOnMissingBean` sees only the beans registered
 * before it, so the module's implementations of the core's ports (`deviceTokenService`,
 * `smtpMailService`, `externalMailService`) have to exist by the time the no-op and console
 * defaults are considered, or both would be registered.
 *
 * The module's tables live in the `notification` schema, migrated by its own Flyway
 * (`notificationFlyway`, [NotificationFlywayConfig]) after the core's.
 *
 * The beans that implement a core port are `@Fallback` for that port, so a consumer's own
 * `DeviceRegistrationRevoker` or `EmailService` wins over them as it wins over the core defaults.
 */
@AutoConfiguration(after = [AuthAutoConfiguration::class], before = [CoreDefaultsAutoConfiguration::class])
@EnableConfigurationProperties(DeviceTokenProperties::class)
@Import(
    NotificationConfig::class,
    MailConfig::class,
    FirebaseConfig::class,
    NotificationFlywayConfig::class,
    NotificationProductionSafetyConfiguration::class
)
class NotificationAutoConfiguration {

    @Bean
    @Fallback
    @ConditionalOnMissingBean
    fun deviceTokenService(
        deviceTokenRepository: DeviceTokenRepository,
        deviceTokenProperties: DeviceTokenProperties
    ): DeviceTokenService = DeviceTokenService(deviceTokenRepository, deviceTokenProperties)

    @Bean
    @ConditionalOnMissingBean
    fun notificationPreferenceService(
        notificationPreferenceRepository: NotificationPreferenceRepository
    ): NotificationPreferenceService = NotificationPreferenceService(notificationPreferenceRepository)

    @Bean
    @ConditionalOnMissingBean
    fun notificationDispatcher(
        pushService: PushService,
        notificationHistoryRepository: NotificationHistoryRepository,
        deviceTokenService: DeviceTokenService
    ): NotificationDispatcher =
        NotificationDispatcher(pushService, notificationHistoryRepository, deviceTokenService)

    /**
     * In-process push delivery on the starter's executor. Declare a [PushJobPublisher] bean to send
     * push jobs through Kafka, RabbitMQ, Redis or another broker; its listener calls
     * [NotificationDispatcher.dispatch].
     */
    @Bean
    @ConditionalOnMissingBean
    fun pushJobPublisher(notificationDispatcher: NotificationDispatcher): PushJobPublisher =
        AsyncPushJobPublisher(notificationDispatcher)

    @Bean
    @ConditionalOnMissingBean
    fun notificationService(
        notificationHistoryRepository: NotificationHistoryRepository,
        pushJobPublisher: PushJobPublisher,
        notificationPreferenceService: NotificationPreferenceService,
        deviceTokenService: DeviceTokenService,
        topicService: TopicService,
        afterCommitRunner: AfterCommitRunner
    ): NotificationService = NotificationService(
        notificationHistoryRepository, pushJobPublisher, notificationPreferenceService,
        deviceTokenService, topicService, afterCommitRunner
    )

    @Bean
    @ConditionalOnMissingBean
    fun topicService(
        notificationTopicRepository: NotificationTopicRepository,
        pushService: PushService,
        deviceTokenService: DeviceTokenService
    ): TopicService = TopicService(notificationTopicRepository, pushService, deviceTokenService)

    // --- mail-facing services ---

    /** The default [MailboxReader]; a consumer's own reader (Gmail API, Graph, …) replaces it. */
    @Bean
    @ConditionalOnMissingBean(MailboxReader::class)
    fun imapService(mailProperties: MailProperties): ImapService = ImapService(mailProperties)

    @Bean
    @ConditionalOnMissingBean
    fun mailHistoryService(mailHistoryRepository: MailHistoryRepository): MailHistoryService =
        MailHistoryService(mailHistoryRepository)

    @Bean
    @ConditionalOnMissingBean
    fun mailSendPolicy(
        mailHistoryRepository: MailHistoryRepository,
        mailProperties: MailProperties
    ): MailSendPolicy = MailSendPolicy(mailHistoryRepository, mailProperties)

    // --- web layer ---

    /** Admin-only mail and broadcast paths, applied by the core's filter chain before every public path. */
    @Bean
    @ConditionalOnMissingBean
    fun notificationAuthorizationRules(): NotificationAuthorizationRules = NotificationAuthorizationRules()

    @Bean
    @ConditionalOnMissingBean
    fun deviceTokenController(
        deviceTokenService: DeviceTokenService,
        topicService: TopicService
    ): DeviceTokenController = DeviceTokenController(deviceTokenService, topicService)

    /**
     * Push sending and history. Keeps the bean name `notificationController` of the controller it
     * was split from (0.2.2), so a consumer's reference to that name still finds the send endpoints.
     */
    @Bean
    @ConditionalOnMissingBean
    fun notificationController(notificationService: NotificationService): PushSendController =
        PushSendController(notificationService)

    @Bean
    @ConditionalOnMissingBean
    fun notificationPreferenceController(
        notificationPreferenceService: NotificationPreferenceService
    ): NotificationPreferenceController = NotificationPreferenceController(notificationPreferenceService)

    @Bean
    @ConditionalOnMissingBean
    fun topicAdminController(topicService: TopicService): TopicAdminController =
        TopicAdminController(topicService)

    @Bean
    @ConditionalOnMissingBean
    fun mailController(
        mailService: MailService,
        mailboxReader: MailboxReader,
        mailHistoryService: MailHistoryService
    ): MailController = MailController(mailService, mailboxReader, mailHistoryService)
}
