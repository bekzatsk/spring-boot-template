package kz.innlab.consumer

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.GreenMailUtil
import com.icegreen.greenmail.util.ServerSetupTest
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.authentication.service.CodeDispatcher
import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.EmailOtpService
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmtpEmailService
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.AdminUserService
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.service.NoOpDeviceRegistrationRevoker
import kz.innlab.starter.user.service.UserProvisioningService
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.ApplicationContext
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import jakarta.servlet.Filter
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.user.model.Role
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * The core (authentication, user, shared, config) has to run without the notification module's
 * beans, on its own default ports: a no-op [DeviceRegistrationRevoker], [ConsoleEmailService] and,
 * with `app.mail.enabled=true`, [SmtpEmailService]. That the notification beans win over them when
 * the module is present is checked in `CoreWithNotificationTest` in notification-spring-boot-starter.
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

    @Test
    fun `core starts without notification beans on its default ports`() {
        coreOnlyContextRunner().run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBeanNamesForType(DeviceRegistrationRevoker::class.java))
                .containsExactly("noOpDeviceRegistrationRevoker")
            assertThat(context.getBean(DeviceRegistrationRevoker::class.java))
                .isInstanceOf(NoOpDeviceRegistrationRevoker::class.java)
            assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("consoleEmailService")
            assertThat(context.getBean(EmailService::class.java)).isInstanceOf(ConsoleEmailService::class.java)
        }
    }

    /**
     * spring-boot-starter-mail is optional in the core: an application without it has neither
     * Spring's mail support nor Jakarta Mail. The core must start there — on [ConsoleEmailService],
     * even with `app.mail.enabled=true` — so no bean the core registers may carry a mail type in its
     * signature outside the `@ConditionalOnClass` nested configuration.
     */
    @Test
    fun `core starts without mail classes on the classpath`() {
        coreOnlyContextRunner("app.mail.enabled=true", "app.mail.smtp.host=localhost")
            .withClassLoader(FilteredClassLoader(JavaMailSender::class.java))
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean("javaMailSender")
                assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("consoleEmailService")
                assertThat(context.getBean(EmailService::class.java)).isInstanceOf(ConsoleEmailService::class.java)
            }
        coreOnlyContextRunner()
            .withClassLoader(FilteredClassLoader("org.springframework.mail", "jakarta.mail"))
            .run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("consoleEmailService")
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
            val claimed = context.getBean(UserProvisioningService::class.java).findOrCreateEmailOtpUser("claimed@example.com")
            assertThat(claimed.id).isEqualTo(squatted.id)
            assertThat(claimed.emailVerified).isTrue()
            assertThat(claimed.passwordHash).isNull()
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
    fun `code dispatcher sends after commit and never for a rolled-back transaction`() {
        coreOnlyContextRunner("app.mail.enabled=true")
            .withGreenMailSender()
            .run { context ->
                val codeDispatcher = context.getBean(CodeDispatcher::class.java)
                val transactions = TransactionTemplate(context.getBean(PlatformTransactionManager::class.java))

                transactions.executeWithoutResult {
                    codeDispatcher.sendEmail("commit@example.com", "111111", VerificationPurpose.VERIFY_EMAIL)
                    assertThat(greenMail.receivedMessages).describedAs("sent before commit").isEmpty()
                }
                assertThat(greenMail.receivedMessages.map { it.allRecipients.single().toString() })
                    .containsExactly("commit@example.com")

                transactions.executeWithoutResult { status ->
                    codeDispatcher.sendEmail("rollback@example.com", "222222", VerificationPurpose.VERIFY_EMAIL)
                    status.setRollbackOnly()
                }
                assertThat(greenMail.receivedMessages).hasSize(1)

                // The background mode defers to the executor only after commit, too.
                transactions.executeWithoutResult { status ->
                    codeDispatcher.sendEmail(
                        "late-rollback@example.com", "333333", VerificationPurpose.FORGOT_PASSWORD,
                        CodeDispatcher.Mode.BACKGROUND
                    )
                    status.setRollbackOnly()
                }
                transactions.executeWithoutResult {
                    codeDispatcher.sendEmail(
                        "late@example.com", "444444", VerificationPurpose.FORGOT_PASSWORD,
                        CodeDispatcher.Mode.BACKGROUND
                    )
                }
                await().atMost(Duration.ofSeconds(10)).until { greenMail.receivedMessages.size >= 2 }
                assertThat(greenMail.receivedMessages.map { it.allRecipients.single().toString() })
                    .containsExactly("commit@example.com", "late@example.com")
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

    /** The core brings its own JavaMailSender: a core-only application only sets app.mail.*. */
    @Test
    fun `core-only context with mail enabled builds its own mail sender and delivers a code`() {
        coreOnlyContextRunner(
            "app.mail.enabled=true",
            "app.mail.smtp.host=localhost",
            "app.mail.smtp.port=${greenMail.smtp.port}",
            "app.mail.smtp.from=codes@example.com"
        ).run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBeanNamesForType(JavaMailSender::class.java)).containsExactly("javaMailSender")
            assertThat(context.getBeanNamesForType(EmailService::class.java)).containsExactly("smtpEmailService")

            context.getBean(EmailService::class.java).sendCode("plain@example.com", "730215", "EMAIL_LOGIN")

            val message = greenMail.receivedMessages.single()
            assertThat(message.allRecipients.single().toString()).isEqualTo("plain@example.com")
            assertThat(GreenMailUtil.getBody(message)).contains("730215")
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

    /** Signed in as an admin, so neither authentication nor the admin rules answer first. */
    @Test
    fun `notification and mail endpoints are 404 without the notification module`() {
        coreOnlyContextRunner().run { context ->
            notificationPaths.forEach { path ->
                assertThat(statusOf(context, path)).describedAs(path).isEqualTo(404)
            }
        }
    }
}
