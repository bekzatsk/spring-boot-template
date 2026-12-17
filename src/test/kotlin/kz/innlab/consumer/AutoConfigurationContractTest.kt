package kz.innlab.consumer

import kz.innlab.starter.authentication.controller.AccountManagementController
import kz.innlab.starter.authentication.controller.AppleAuthController
import kz.innlab.starter.authentication.controller.AuthController
import kz.innlab.starter.authentication.controller.EmailOtpController
import kz.innlab.starter.authentication.controller.GoogleAccountLinkController
import kz.innlab.starter.authentication.controller.GoogleAuthController
import kz.innlab.starter.authentication.controller.LocalAuthController
import kz.innlab.starter.authentication.controller.PhoneAuthController
import kz.innlab.starter.authentication.controller.TelegramAuthController
import kz.innlab.starter.authentication.controller.TelegramWebhookController
import kz.innlab.starter.authentication.controller.TelegramGatewayCallbackController
import kz.innlab.starter.authentication.cookie.AuthResponseCookieAdvice
import kz.innlab.starter.authentication.exception.AuthExceptionHandler
import kz.innlab.starter.authentication.exception.NotFoundExceptionHandler
import kz.innlab.starter.authentication.filter.ApiAccessDeniedHandler
import kz.innlab.starter.authentication.filter.ApiAuthenticationEntryPoint
import kz.innlab.starter.authentication.filter.RequiredActionFilter
import kz.innlab.starter.authentication.service.AccountManagementService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.authentication.service.TelegramBotService
import kz.innlab.starter.authentication.service.AppleOAuth2Service
import kz.innlab.starter.authentication.service.AuthTokenIssuer
import kz.innlab.starter.authentication.service.EmailOtpService
import kz.innlab.starter.authentication.service.GoogleOAuth2Service
import kz.innlab.starter.authentication.service.LocalAuthService
import kz.innlab.starter.authentication.service.LocalUserDetailsService
import kz.innlab.starter.authentication.service.OtpDeliveryService
import kz.innlab.starter.authentication.service.PhoneOtpService
import kz.innlab.starter.authentication.service.RefreshTokenFamilyRevoker
import kz.innlab.starter.authentication.service.RefreshTokenService
import kz.innlab.starter.authentication.service.TelegramAuthService
import kz.innlab.starter.authentication.service.TelegramGatewayReportService
import kz.innlab.starter.authentication.service.TelegramGatewayService
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.authentication.service.VerificationAttemptRecorder
import kz.innlab.starter.authentication.service.VerificationCodeService
import kz.innlab.starter.authentication.service.VerificationEmailMessages
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.ConsoleEmailService
import kz.innlab.starter.authentication.service.SmtpEmailService
import kz.innlab.starter.user.service.NoOpDeviceRegistrationRevoker
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.JavaMailSenderImpl
import kz.innlab.starter.notification.controller.MailController
import kz.innlab.starter.notification.controller.NotificationController
import kz.innlab.starter.notification.controller.TopicAdminController
import kz.innlab.starter.notification.security.NotificationAuthorizationRules
import kz.innlab.starter.notification.security.NotificationProductionSafetyCheck
import kz.innlab.starter.notification.service.DeviceTokenService
import kz.innlab.starter.notification.service.ImapService
import kz.innlab.starter.notification.service.MailHistoryService
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.notification.service.MailSendPolicy
import kz.innlab.starter.notification.service.NotificationDispatcher
import kz.innlab.starter.notification.service.NotificationPreferenceService
import kz.innlab.starter.notification.service.NotificationService
import kz.innlab.starter.notification.service.TopicService
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.user.controller.AdminUserController
import kz.innlab.starter.user.controller.UserController
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.AdminUserService
import kz.innlab.starter.user.service.RoleService
import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.user.controller.AdminRoleController
import kz.innlab.starter.user.service.UserService
import kz.innlab.starter.AuthAutoConfiguration
import kz.innlab.starter.autoconfigure.CoreDefaultsAutoConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.context.annotation.Import
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.jupiter.api.Test
import java.beans.Introspector
import kotlin.reflect.KClass

/**
 * Pins the starter's published bean contract: which beans a consumer application gets, and under
 * which names. Bean names matter beyond documentation — @Qualifier, @Async and
 * @ConditionalOnMissingBean(name = …) resolve by name, inside this starter and in consumer code.
 *
 * Built from [consumerContextRunner], not from `@SpringBootTest`: the earlier version of this test
 * booted `AuthStarterApplication`, whose package scan supplied any bean the auto-configuration
 * forgot, and so passed against an artifact whose cookie mode was dead.
 */
class AutoConfigurationContractTest {

    /** Registered regardless of which providers are switched on. */
    private val alwaysPresent: List<KClass<*>> = listOf(
        // authentication
        AccountManagementService::class,
        AuthTokenIssuer::class,
        OtpDeliveryService::class,
        RefreshTokenFamilyRevoker::class,
        RefreshTokenService::class,
        TokenService::class,
        VerificationAttemptRecorder::class,
        VerificationCodeService::class,
        VerificationEmailMessages::class,
        AccountManagementController::class,
        AuthController::class,
        AuthResponseCookieAdvice::class,
        AuthExceptionHandler::class,
        NotFoundExceptionHandler::class,
        ApiAccessDeniedHandler::class,
        ApiAuthenticationEntryPoint::class,
        RequiredActionFilter::class,
        // notification
        DeviceTokenService::class,
        ImapService::class,
        MailHistoryService::class,
        MailSendPolicy::class,
        NotificationDispatcher::class,
        NotificationPreferenceService::class,
        NotificationService::class,
        TopicService::class,
        MailController::class,
        NotificationController::class,
        TopicAdminController::class,
        NotificationAuthorizationRules::class,
        // user
        AdminUserService::class,
        RoleService::class,
        AdminRoleController::class,
        UserService::class,
        AdminUserController::class,
        UserController::class,
        // shared
        AfterCommitRunner::class,
        RateLimiter::class
    )

    /** Registered because the shared test configuration enables these providers. */
    private val enabledByTestConfig: List<KClass<*>> = listOf(
        GoogleOAuth2Service::class,
        GoogleAuthController::class,
        GoogleAccountLinkController::class,
        AppleOAuth2Service::class,
        AppleAuthController::class,
        TelegramAuthService::class,
        TelegramAuthController::class,
        TelegramWebhookController::class,
        LocalAuthService::class,
        LocalUserDetailsService::class,
        LocalAuthController::class,
        EmailOtpService::class,
        EmailOtpController::class,
        PhoneOtpService::class,
        PhoneAuthController::class
    )

    private val contractTypes = alwaysPresent + enabledByTestConfig

    private fun conventionalName(type: KClass<*>) = Introspector.decapitalize(type.java.simpleName)

    @Test
    fun `every starter bean is registered under its conventional name`() {
        consumerContextRunner().run { context ->
            val missing = contractTypes.filterNot { context.containsBean(conventionalName(it)) }
            assertThat(missing.map { it.simpleName })
                .describedAs("beans missing or renamed — consumer @Qualifier/@Async references break")
                .isEmpty()
        }
    }

    @Test
    fun `each conventional name resolves to the expected type`() {
        consumerContextRunner().run { context ->
            contractTypes.forEach { type ->
                assertThat(context.getBean(conventionalName(type)))
                    .describedAs("bean '%s'", conventionalName(type))
                    .isInstanceOf(type.java)
            }
        }
    }

    @Test
    fun `exactly one bean is published per starter type`() {
        consumerContextRunner().run { context ->
            val duplicated = contractTypes.filter {
                context.getBeanNamesForType(it.java).size != 1
            }
            assertThat(duplicated.map { it.simpleName }).isEmpty()
        }
    }

    /**
     * The ports a consumer plugs a real provider into. Each has a default implementation declared
     * with @ConditionalOnMissingBean, and each is consumed through ObjectProvider or Optional
     * somewhere in the starter — so a missing default is silent rather than fatal.
     */
    @Test
    fun `every replaceable service port resolves to exactly one implementation`() {
        val ports = listOf(
            SmsService::class,
            EmailService::class,
            MailService::class,
            PushService::class,
            RateLimiter::class,
            DeviceRegistrationRevoker::class,
            // telegram is enabled by the shared test configuration
            TelegramBotService::class
        )
        consumerContextRunner().run { context ->
            val unsatisfied = ports.filter { context.getBeanNamesForType(it.java).size != 1 }
            assertThat(unsatisfied.map { it.simpleName })
                .describedAs("no default implementation — injected optionally, so absence is silent")
                .isEmpty()
        }
    }

    /** Off in the shared test configuration; switched on here so its name is pinned too. */
    @Test
    fun `telegram gateway is registered under its conventional name when enabled`() {
        consumerContextRunner(
            "app.auth.telegram-gateway.enabled=true",
            "app.auth.telegram-gateway.token=gw-test-token"
        ).run { context ->
            listOf(
                TelegramGatewayService::class,
                TelegramGatewayReportService::class,
                TelegramGatewayCallbackController::class
            ).forEach { type ->
                assertThat(context.getBean(conventionalName(type))).isInstanceOf(type.java)
                assertThat(context.getBeanNamesForType(type.java)).hasSize(1)
            }
        }
    }

    /**
     * Defaults of the core's ports, published by CoreDefaultsAutoConfiguration. They are visible
     * only where nothing better exists — without the notification module, or with mail switched on
     * but no notification mail service — so they are pinned from those contexts.
     */
    @Test
    fun `core port defaults are registered under their conventional names`() {
        coreOnlyContextRunner().run { context ->
            listOf(NoOpDeviceRegistrationRevoker::class, ConsoleEmailService::class).forEach { type ->
                assertThat(context.getBean(conventionalName(type))).isInstanceOf(type.java)
                assertThat(context.getBeanNamesForType(type.java)).hasSize(1)
            }
        }
        coreOnlyContextRunner("app.mail.enabled=true")
            .withBean(JavaMailSender::class.java, { JavaMailSenderImpl() })
            .run { context ->
                assertThat(context.getBean(conventionalName(SmtpEmailService::class)))
                    .isInstanceOf(SmtpEmailService::class.java)
                assertThat(context.getBeanNamesForType(EmailService::class.java)).hasSize(1)
            }
        consumerContextRunner().run { context ->
            assertThat(context.getBean(conventionalName(ConsoleEmailService::class)))
                .isInstanceOf(ConsoleEmailService::class.java)
        }
    }

    /**
     * Registered only under a production profile, so the contexts above cannot see them; pinned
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
     * Notification is an auto-configuration of its own, listed in AutoConfiguration.imports and
     * processed after the core's beans and before CoreDefaultsAutoConfiguration, so its
     * implementations are registered before the core defaults check for them.
     */
    @Test
    fun `notification is a separate auto-configuration ordered before the core defaults`() {
        val name = "kz.innlab.starter.notification.autoconfigure.NotificationAutoConfiguration"
        assertThat(starterAutoConfigurations().map { it.name })
            .contains(AuthAutoConfiguration::class.java.name, CoreDefaultsAutoConfiguration::class.java.name, name)

        val notification = Class.forName(name)
        val annotation = notification.getAnnotation(AutoConfiguration::class.java)
        assertThat(annotation).describedAs("@AutoConfiguration on $name").isNotNull
        assertThat(annotation.after.map { it.java }).contains(AuthAutoConfiguration::class.java)
        assertThat(annotation.before.map { it.java }).contains(CoreDefaultsAutoConfiguration::class.java)

        assertThat(AuthAutoConfiguration::class.java.getAnnotation(Import::class.java).value.map { it.java })
            .describedAs("core imports nothing from notification")
            .noneMatch { it.packageName.startsWith("kz.innlab.starter.notification") }
    }

    /**
     * Code outside `kz.innlab.starter.notification` does not depend on it, so the package can move
     * into its own artifact. Comments (KDoc links) are allowed.
     */
    @Test
    fun `no main class outside notification references the notification package`() {
        val root = Paths.get("src/main/kotlin/kz/innlab/starter")
        assertThat(root).isDirectory()
        val offenders = Files.walk(root).use { paths ->
            paths.filter { it.toString().endsWith(".kt") && !it.startsWith(root.resolve("notification")) }
                .toList()
                .flatMap { file ->
                    Files.readAllLines(file)
                        .filter { line ->
                            val code = line.trim()
                            !code.startsWith("*") && !code.startsWith("/*") && !code.startsWith("//") &&
                                code.contains("kz.innlab.starter.notification")
                        }
                        .map { "${root.relativize(file)}: ${it.trim()}" }
                }
        }
        assertThat(offenders).isEmpty()
    }

    @Test
    fun `spring data repositories are picked up from the starter package`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBeanNamesForType(UserRepository::class.java)).hasSize(1)
        }
    }
}
