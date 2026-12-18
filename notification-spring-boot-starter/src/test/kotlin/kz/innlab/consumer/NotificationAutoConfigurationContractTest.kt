package kz.innlab.consumer

import kz.innlab.starter.AuthAutoConfiguration
import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.autoconfigure.CoreDefaultsAutoConfiguration
import kz.innlab.starter.notification.autoconfigure.NotificationAutoConfiguration
import kz.innlab.starter.notification.controller.DeviceTokenController
import kz.innlab.starter.notification.controller.MailController
import kz.innlab.starter.notification.controller.NotificationPreferenceController
import kz.innlab.starter.notification.controller.PushSendController
import kz.innlab.starter.notification.controller.TopicAdminController
import kz.innlab.starter.notification.repository.DeviceTokenRepository
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.notification.repository.NotificationHistoryRepository
import kz.innlab.starter.notification.repository.NotificationPreferenceRepository
import kz.innlab.starter.notification.repository.NotificationTopicRepository
import kz.innlab.starter.notification.security.NotificationAuthorizationRules
import kz.innlab.starter.notification.security.NotificationProductionSafetyCheck
import kz.innlab.starter.notification.service.DeviceTokenService
import kz.innlab.starter.notification.service.ImapService
import kz.innlab.starter.notification.service.MailHistoryService
import kz.innlab.starter.notification.service.MailSendPolicy
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.MailboxReader
import kz.innlab.starter.notification.service.NotificationDispatcher
import kz.innlab.starter.notification.service.PushJobPublisher
import kz.innlab.starter.notification.service.NotificationPreferenceService
import kz.innlab.starter.notification.service.NotificationService
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.notification.service.TopicService
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfiguration
import java.beans.Introspector
import kotlin.reflect.KClass

/**
 * Pins the notification module's published bean contract, from the position of a consumer that
 * depends on notification-spring-boot-starter (and through it on the core). The core's own
 * contract is pinned by `AutoConfigurationContractTest` in auth-spring-boot-starter.
 */
class NotificationAutoConfigurationContractTest {

    /** Registered regardless of which providers are switched on. */
    private val alwaysPresent: List<KClass<*>> = listOf(
        DeviceTokenService::class,
        ImapService::class,
        MailHistoryService::class,
        MailSendPolicy::class,
        NotificationDispatcher::class,
        PushJobPublisher::class,
        NotificationPreferenceService::class,
        NotificationService::class,
        TopicService::class,
        MailController::class,
        DeviceTokenController::class,
        NotificationPreferenceController::class,
        TopicAdminController::class,
        NotificationAuthorizationRules::class
    )

    private fun conventionalName(type: KClass<*>) = Introspector.decapitalize(type.java.simpleName)

    /**
     * The push-send controller was split out of `NotificationController` in 0.2.2 and kept that
     * controller's bean name rather than taking its conventional one.
     */
    @Test
    fun `push sending keeps the bean name of the controller it was split from`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBean("notificationController")).isInstanceOf(PushSendController::class.java)
            assertThat(context.getBeanNamesForType(PushSendController::class.java)).containsExactly("notificationController")
        }
    }

    /** The inbox is read through the [MailboxReader] port; `imapService` is its default. */
    @Test
    fun `the mailbox reader port resolves to the imap default`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBeanNamesForType(MailboxReader::class.java)).containsExactly("imapService")
        }
    }

    @Test
    fun `every notification bean is registered under its conventional name`() {
        consumerContextRunner().run { context ->
            val missing = alwaysPresent.filterNot { context.containsBean(conventionalName(it)) }
            assertThat(missing.map { it.simpleName })
                .describedAs("beans missing or renamed — consumer @Qualifier/@Async references break")
                .isEmpty()
        }
    }

    @Test
    fun `each conventional name resolves to the expected type`() {
        consumerContextRunner().run { context ->
            alwaysPresent.forEach { type ->
                assertThat(context.getBean(conventionalName(type)))
                    .describedAs("bean '%s'", conventionalName(type))
                    .isInstanceOf(type.java)
            }
        }
    }

    @Test
    fun `exactly one bean is published per notification type`() {
        consumerContextRunner().run { context ->
            val duplicated = alwaysPresent.filter { context.getBeanNamesForType(it.java).size != 1 }
            assertThat(duplicated.map { it.simpleName }).isEmpty()
        }
    }

    /**
     * The module's own ports and the core ports it implements: each resolves to exactly one bean
     * with both starters on the classpath.
     */
    @Test
    fun `every replaceable service port resolves to exactly one implementation`() {
        val ports = listOf(
            MailService::class,
            MailboxReader::class,
            PushService::class,
            EmailService::class,
            DeviceRegistrationRevoker::class
        )
        consumerContextRunner().run { context ->
            val unsatisfied = ports.filter { context.getBeanNamesForType(it.java).size != 1 }
            assertThat(unsatisfied.map { it.simpleName })
                .describedAs("no default implementation — injected optionally, so absence is silent")
                .isEmpty()
        }
    }

    /** With notification present the console default still answers for EmailService while mail is off. */
    @Test
    fun `the core's console email default stays under its conventional name`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBean(conventionalName(ConsoleEmailService::class)))
                .isInstanceOf(ConsoleEmailService::class.java)
        }
    }

    /**
     * Registered only under a production profile, so the contexts above cannot see it; pinned
     * from a production consumer context instead.
     */
    @Test
    fun `production guards are registered under their conventional names`() {
        consumerContextRunner().inProduction("app.security.allow-console-fallbacks=true").run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBean(conventionalName(NotificationProductionSafetyCheck::class)))
                .isInstanceOf(NotificationProductionSafetyCheck::class.java)
            assertThat(context.getBeanNamesForType(NotificationProductionSafetyCheck::class.java)).hasSize(1)
            assertThat(context.containsBean("productionSafetyGuard")).isTrue()
        }
    }

    /**
     * Notification is an auto-configuration of its own, listed in this module's
     * AutoConfiguration.imports and processed after the core's beans and before
     * CoreDefaultsAutoConfiguration, so its implementations are registered before the core defaults
     * check for them.
     */
    @Test
    fun `notification is a separate auto-configuration ordered before the core defaults`() {
        assertThat(starterAutoConfigurations()).contains(
            AuthAutoConfiguration::class.java,
            CoreDefaultsAutoConfiguration::class.java,
            NotificationAutoConfiguration::class.java
        )

        val annotation = NotificationAutoConfiguration::class.java.getAnnotation(AutoConfiguration::class.java)
        assertThat(annotation).describedAs("@AutoConfiguration on NotificationAutoConfiguration").isNotNull
        assertThat(annotation.after.map { it.java }).contains(AuthAutoConfiguration::class.java)
        assertThat(annotation.before.map { it.java }).contains(CoreDefaultsAutoConfiguration::class.java)
    }

    /**
     * The module declares no `@AutoConfigurationPackage` of its own: the core's, on
     * `kz.innlab.starter`, covers the notification entities and repositories once both jars are on
     * the classpath.
     */
    @Test
    fun `notification repositories are created from the core's auto-configuration package`() {
        consumerContextRunner().run { context ->
            listOf(
                DeviceTokenRepository::class,
                MailHistoryRepository::class,
                NotificationHistoryRepository::class,
                NotificationPreferenceRepository::class,
                NotificationTopicRepository::class,
                UserRepository::class
            ).forEach { type ->
                assertThat(context.getBeanNamesForType(type.java)).describedAs(type.simpleName).hasSize(1)
            }
        }
    }
}
