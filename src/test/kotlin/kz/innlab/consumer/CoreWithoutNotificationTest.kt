package kz.innlab.consumer

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.GreenMailUtil
import com.icegreen.greenmail.util.ServerSetupTest
import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.EmailOtpService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmtpEmailService
import kz.innlab.starter.notification.service.DeviceTokenService
import kz.innlab.starter.notification.service.EmailAttachment
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.AdminUserService
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.service.NoOpDeviceRegistrationRevoker
import kz.innlab.starter.user.service.UserService
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.util.ClassUtils
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * The core (authentication, user, shared, config) has to run without the notification module's
 * beans, on its own default ports: a no-op [DeviceRegistrationRevoker], [ConsoleEmailService] and,
 * with `app.mail.enabled=true`, [SmtpEmailService]. With the notification beans present they win,
 * and the application still has exactly one implementation of each port.
 */
class CoreWithoutNotificationTest {

    companion object {
        private val greenMail = GreenMail(ServerSetupTest.SMTP.dynamicPort())
        private val databases = AtomicInteger()

        @JvmStatic
        @BeforeAll
        fun startMailServer() = greenMail.start()

        @JvmStatic
        @AfterAll
        fun stopMailServer() = greenMail.stop()
    }

    @BeforeEach
    fun purgeMail() = greenMail.purgeEmailFromAllMailboxes()

    /** A database of its own: these tests write rows, and the default H2 one outlives the context. */
    private fun ownDatabase() =
        "spring.datasource.url=jdbc:h2:mem:core-only-${databases.incrementAndGet()};DB_CLOSE_DELAY=-1;" +
            "INIT=CREATE SCHEMA IF NOT EXISTS AUTH"

    private fun WebApplicationContextRunner.withGreenMailSender() =
        withBean("javaMailSender", JavaMailSender::class.java, {
            JavaMailSenderImpl().apply {
                host = "localhost"
                port = greenMail.smtp.port
            }
        })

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
    fun `core starts without notification beans on its default ports`() {
        coreOnlyContextRunner().run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context).doesNotHaveBean(DeviceTokenService::class.java)
            assertThat(context).doesNotHaveBean(MailService::class.java)
            assertThat(context.getBeanNamesForType(DeviceRegistrationRevoker::class.java))
                .containsExactly("noOpDeviceRegistrationRevoker")
            assertThat(context.getBean(DeviceRegistrationRevoker::class.java))
                .isInstanceOf(NoOpDeviceRegistrationRevoker::class.java)
            assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("consoleEmailService")
            assertThat(context.getBean(EmailService::class.java)).isInstanceOf(ConsoleEmailService::class.java)
        }
    }

    @Test
    fun `users are deleted and unverified accounts reclaimed without notification`() {
        coreOnlyContextRunner(ownDatabase()).run { context ->
            val users = context.getBean(UserRepository::class.java)

            val doomed = users.save(User(email = "doomed@example.com").also { it.linkProvider(AuthProvider.LOCAL) })
            context.getBean(AdminUserService::class.java).deleteUser(UUID.randomUUID(), doomed.id)
            assertThat(users.findById(doomed.id)).isEmpty

            // Reclaiming an unverified account is the flow that revokes push devices.
            val squatted = users.save(User(email = "claimed@example.com").also {
                it.linkProvider(AuthProvider.LOCAL)
                it.passwordHash = "squatter-hash"
                it.emailVerified = false
            })
            val claimed = context.getBean(UserService::class.java).findOrCreateEmailOtpUser("claimed@example.com")
            assertThat(claimed.id).isEqualTo(squatted.id)
            assertThat(claimed.emailVerified).isTrue()
            assertThat(claimed.passwordHash).isNull()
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

    @Test
    fun `smtp email service delivers a code over SMTP when notification is absent`() {
        coreOnlyContextRunner("app.mail.enabled=true", "app.mail.smtp.from=codes@example.com")
            .withGreenMailSender()
            .run { context ->
                assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("smtpEmailService")
                assertThat(context).doesNotHaveBean(ConsoleEmailService::class.java)

                context.getBean(EmailService::class.java).sendCode("otp@example.com", "482913", "EMAIL_LOGIN")

                val message = greenMail.receivedMessages.single()
                val body = GreenMailUtil.getBody(message)
                assertThat(message.allRecipients.single().toString()).isEqualTo("otp@example.com")
                assertThat(message.from.single().toString()).isEqualTo("codes@example.com")
                // Copy comes from VerificationEmailMessages, not from the purpose name.
                assertThat(message.subject).isEqualTo("Your sign-in code")
                assertThat(body).contains("482913")
            }
    }

    @Test
    fun `smtp email service sends after commit and never for a rolled-back transaction`() {
        coreOnlyContextRunner("app.mail.enabled=true")
            .withGreenMailSender()
            .run { context ->
                val emailService = context.getBean(EmailService::class.java)
                val transactions = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

                transactions.executeWithoutResult {
                    emailService.sendCode("commit@example.com", "111111", "VERIFY_EMAIL")
                    assertThat(greenMail.receivedMessages).describedAs("sent before commit").isEmpty()
                }
                assertThat(greenMail.receivedMessages.map { it.allRecipients.single().toString() })
                    .containsExactly("commit@example.com")

                transactions.executeWithoutResult { status ->
                    emailService.sendCode("rollback@example.com", "222222", "VERIFY_EMAIL")
                    status.setRollbackOnly()
                }
                assertThat(greenMail.receivedMessages).hasSize(1)
            }
    }

    /** The 0.1.7 regression: a second after-commit deferral inside the first never ran. */
    @Test
    fun `email OTP request delivers its code through smtp email service`() {
        coreOnlyContextRunner(ownDatabase(), "app.mail.enabled=true")
            .withGreenMailSender()
            .run { context ->
                context.getBean(EmailOtpService::class.java).sendOtp("login@example.com")

                await().atMost(Duration.ofSeconds(10)).until { greenMail.receivedMessages.isNotEmpty() }
                val message = greenMail.receivedMessages.single()
                assertThat(message.allRecipients.single().toString()).isEqualTo("login@example.com")
                assertThat(GreenMailUtil.getBody(message)).containsPattern("\\b\\d{6}\\b")
            }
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
