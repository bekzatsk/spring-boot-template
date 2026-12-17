package kz.innlab.consumer

import jakarta.servlet.Filter
import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmtpEmailService
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.service.DeviceTokenService
import kz.innlab.starter.notification.service.EmailAttachment
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.service.NoOpDeviceRegistrationRevoker
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.util.ClassUtils
import org.springframework.web.context.WebApplicationContext
import java.util.UUID

/**
 * The notification module on top of the core: its implementations of the core's ports
 * (`deviceTokenService`, `smtpMailService`, `externalMailService`) take over from the core defaults,
 * the application still has exactly one implementation of each port, and a consumer's own bean wins
 * over both. The core alone is covered by `CoreWithoutNotificationTest` in auth-spring-boot-starter.
 */
class CoreWithNotificationTest {

    /**
     * Every bean of a context by name, with its user-visible type. Configuration classes are left
     * out: they are how the beans got there, not what an application injects.
     */
    private fun beans(context: ApplicationContext): Map<String, Class<*>> =
        context.beanDefinitionNames.mapNotNull { name ->
            context.getType(name)?.let { name to ClassUtils.getUserClass(it) }
        }.filter { (_, type) -> !AnnotatedElementUtils.hasAnnotation(type, Configuration::class.java) }
            .toMap()

    private fun isNotificationService(type: Class<*>) =
        type.packageName.startsWith("kz.innlab.starter.notification.") && !type.packageName.endsWith(".repository")

    /**
     * The core-only context is judged by what it holds, compared with the full starter: it lacks
     * the notification services and keeps every other bean — the starter's and the ones its
     * configurations declare with library types (OpenAPI, JWT, security) — under the same name
     * and type.
     */
    @Test
    fun `core-only context is the full starter minus the notification services`() {
        lateinit var full: Map<String, Class<*>>
        consumerContextRunner().run { full = beans(it) }
        assertThat(full.values.filter(::isNotificationService))
            .describedAs("the full starter has notification services to drop")
            .isNotEmpty

        coreOnlyContextRunner().run { context ->
            val core = beans(context)
            assertThat(core.filterValues(::isNotificationService).keys)
                .describedAs("notification services in the core-only context")
                .isEmpty()

            val expected = full.filterValues { !isNotificationService(it) }
            val missing = expected.filter { (name, type) -> core[name] != type }.keys
            assertThat(missing).describedAs("core beans missing or of another type without notification").isEmpty()
        }
    }

    @Test
    fun `with notification beans the device token service is the revoker`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBeanNamesForType(DeviceRegistrationRevoker::class.java))
                .containsExactly("deviceTokenService")
            assertThat(context.getBean(DeviceRegistrationRevoker::class.java))
                .isInstanceOf(DeviceTokenService::class.java)
            assertThat(context).doesNotHaveBean(NoOpDeviceRegistrationRevoker::class.java)
        }
    }

    private val notificationPaths = listOf(
        "/api/v1/notifications/tokens",
        "/api/v1/notifications/preferences",
        "/api/v1/mail/history",
        "/api/v1/mail/inbox"
    )

    private fun statusOf(context: ApplicationContext, path: String): Int {
        val token = context.getBean(TokenService::class.java)
            .generateAccessToken(UUID.randomUUID(), setOf(Role.USER, Role.ADMIN))
        val mockMvc = MockMvcBuilders.webAppContextSetup(context as WebApplicationContext)
            .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
            .build()
        return mockMvc.perform(get(path).header("Authorization", "Bearer $token")).andReturn().response.status
    }

    /**
     * Signed in as an admin, so neither authentication nor the admin rules answer first. The core
     * half — 404 without the module — is in `CoreWithoutNotificationTest`.
     */
    @Test
    fun `notification and mail endpoints are mapped with the notification module`() {
        coreOnlyContextRunner().run { context ->
            notificationPaths.forEach { path ->
                assertThat(statusOf(context, path)).describedAs(path).isEqualTo(404)
            }
        }
        consumerContextRunner().run { context ->
            notificationPaths.forEach { path ->
                assertThat(statusOf(context, path)).describedAs(path).isNotEqualTo(404)
            }
        }
    }

    /**
     * A consumer's own implementations win over the notification beans and the core defaults alike.
     * deviceTokenService and smtpMailService implement the core's ports themselves and stay in the
     * context for their own types; for the port they give way.
     */
    @Test
    fun `consumer email service and device revoker win over the notification implementations`() {
        val email = RecordingEmailService()
        val revoker = DeviceRegistrationRevoker { }
        consumerContextRunner("app.mail.enabled=true", "app.mail.smtp.host=localhost")
            .withBean("consumerEmailService", EmailService::class.java, { email })
            .withBean("consumerRevoker", DeviceRegistrationRevoker::class.java, { revoker })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBean(EmailService::class.java)).isSameAs(email)
                assertThat(context.getBean(DeviceRegistrationRevoker::class.java)).isSameAs(revoker)
                assertThat(context).doesNotHaveBean(SmtpEmailService::class.java)
                assertThat(context).doesNotHaveBean(ConsoleEmailService::class.java)
                assertThat(context).doesNotHaveBean(NoOpDeviceRegistrationRevoker::class.java)
                // The notification services keep running for their own types.
                assertThat(context).hasSingleBean(DeviceTokenService::class.java)
                assertThat(context.getBeanNamesForType(MailService::class.java)).containsExactly("smtpMailService")
            }
    }

    @Test
    fun `consumer mail service replaces the notification mail services`() {
        val mail = ConsumerMailService()
        consumerContextRunner("app.mail.enabled=true", "app.mail.smtp.host=localhost")
            .withBean("consumerMailService", MailService::class.java, { mail })
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBeanNamesForType(MailService::class.java)).containsExactly("consumerMailService")
                assertThat(context.getBean(MailService::class.java)).isSameAs(mail)
            }
        consumerContextRunner()
            .withBean("consumerMailService", MailService::class.java, { mail })
            .run { context ->
                assertThat(context.getBeanNamesForType(MailService::class.java)).containsExactly("consumerMailService")
            }
    }

    private class RecordingEmailService : EmailService {
        override fun sendCode(to: String, code: String, purpose: String) = Unit
    }

    @Test
    fun `notification mail services stay the only EmailService when present`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("consoleEmailService")
        }
        consumerContextRunner("app.mail.enabled=true", "app.mail.smtp.host=localhost").run { context ->
            assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("smtpMailService")
        }
        consumerContextRunner("app.mail.enabled=true", "app.mail.external.base-url=http://localhost:9").run { context ->
            assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("externalMailService")
        }
    }

    /** A consumer's own MailService switches smtpMailService off; codes still go out over SMTP. */
    @Test
    fun `smtp email service serves codes next to a consumer mail service`() {
        consumerContextRunner("app.mail.enabled=true", "app.mail.smtp.host=localhost")
            .withBean(MailService::class.java, { ConsumerMailService() })
            .run { context ->
                assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("smtpEmailService")
            }
    }

    private class ConsumerMailService : MailService {
        override fun send(
            to: String,
            subject: String,
            textBody: String?,
            htmlBody: String?,
            attachments: List<EmailAttachment>
        ) = Unit

        override fun sendEmail(
            userId: UUID,
            to: String,
            subject: String,
            textBody: String?,
            htmlBody: String?,
            attachments: List<EmailAttachment>
        ): UUID = UUID.randomUUID()
    }
}
