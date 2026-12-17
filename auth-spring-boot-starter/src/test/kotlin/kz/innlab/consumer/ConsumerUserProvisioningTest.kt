package kz.innlab.consumer

import kz.innlab.starter.authentication.service.EmailOtpService
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.service.RefreshTokenRevoker
import kz.innlab.starter.user.service.RegistrationPolicy
import kz.innlab.starter.user.service.UserProvisioningService
import kz.innlab.starter.user.service.UserService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.concurrent.atomic.AtomicInteger

/**
 * Find-or-create of every sign-in provider lives in [UserProvisioningService] (bean
 * `userProvisioningService`). A consumer's bean of that name replaces it for the providers, and the
 * deprecated [UserService] delegates reach it too.
 */
class ConsumerUserProvisioningTest {

    companion object {
        private val databases = AtomicInteger()
    }

    private fun ownDatabase() =
        "spring.datasource.url=jdbc:h2:mem:provisioning-${databases.incrementAndGet()};DB_CLOSE_DELAY=-1;" +
            "INIT=CREATE SCHEMA IF NOT EXISTS AUTH"

    class RecordingProvisioningService(
        userRepository: UserRepository,
        registrationPolicy: RegistrationPolicy,
        refreshTokenRevoker: RefreshTokenRevoker,
        deviceRegistrationRevoker: DeviceRegistrationRevoker,
        domainEvents: DomainEvents
    ) : UserProvisioningService(
        userRepository, registrationPolicy, refreshTokenRevoker, deviceRegistrationRevoker, domainEvents
    ) {
        val emailOtpUsers = mutableListOf<String>()

        override fun findOrCreateEmailOtpUser(email: String): User {
            emailOtpUsers += email
            return super.findOrCreateEmailOtpUser(email)
        }
    }

    @Configuration(proxyBeanMethods = false)
    class RecordingProvisioningConfig {
        @Bean
        fun userProvisioningService(
            userRepository: UserRepository,
            registrationPolicy: RegistrationPolicy,
            refreshTokenRevoker: RefreshTokenRevoker,
            deviceRegistrationRevoker: DeviceRegistrationRevoker,
            domainEvents: DomainEvents
        ): UserProvisioningService = RecordingProvisioningService(
            userRepository, registrationPolicy, refreshTokenRevoker, deviceRegistrationRevoker, domainEvents
        )
    }

    private fun recorder(context: org.springframework.context.ApplicationContext): RecordingProvisioningService {
        val bean = context.getBean("userProvisioningService")
        return (if (bean is org.springframework.aop.framework.Advised) bean.targetSource.target else bean)
            as RecordingProvisioningService
    }

    @Test
    fun `the default provisioning bean is registered`() {
        consumerContextRunner(ownDatabase()).run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBeanNamesForType(UserProvisioningService::class.java))
                .containsExactly("userProvisioningService")
        }
    }

    @Test
    fun `a consumer's provisioning bean serves the email code sign-in`() {
        consumerContextRunner(ownDatabase(), "app.auth.email-otp.dev-code=482913")
            .withUserConfiguration(RecordingProvisioningConfig::class.java)
            .run { context ->
                assertThat(context).hasNotFailed()
                val emailOtp = context.getBean(EmailOtpService::class.java)

                val sent = emailOtp.sendOtp("otp@example.com")
                emailOtp.verifyOtp(sent.verificationId, "otp@example.com", "482913")

                assertThat(recorder(context).emailOtpUsers).containsExactly("otp@example.com")
                assertThat(context.getBean(UserRepository::class.java).findByEmailIgnoreCase("otp@example.com"))
                    .isNotNull
            }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `the deprecated UserService methods delegate to the provisioning bean`() {
        consumerContextRunner(ownDatabase())
            .withUserConfiguration(RecordingProvisioningConfig::class.java)
            .run { context ->
                val user = context.getBean(UserService::class.java).findOrCreateEmailOtpUser("old@example.com")

                assertThat(recorder(context).emailOtpUsers).containsExactly("old@example.com")
                assertThat(user.emailVerified).isTrue()
            }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `the deprecated createUserByAdmin creates the account through AdminUserService`() {
        consumerContextRunner(ownDatabase()).run { context ->
            // No caller in the security context: a scheduled job, which the fresh-login check allows.
            val created = context.getBean(UserService::class.java)
                .createUserByAdmin("made@example.com", "Password123", "Made", setOf(Role.ADMIN), temporary = true)

            val stored = context.getBean(UserRepository::class.java).findById(created.id).orElseThrow()
            assertThat(stored.email).isEqualTo("made@example.com")
            assertThat(stored.roles).contains(Role.ADMIN)
            assertThat(stored.providers).contains(AuthProvider.LOCAL)
            assertThat(stored.passwordHash).isNotNull()
        }
    }
}
