package kz.innlab.consumer

import kz.innlab.starter.autoconfigure.AuthCoreAutoConfiguration
import kz.innlab.starter.autoconfigure.AuthProvidersAutoConfiguration
import kz.innlab.starter.autoconfigure.CoreDefaultsAutoConfiguration
import kz.innlab.starter.autoconfigure.NotificationAutoConfiguration
import kz.innlab.starter.autoconfigure.UserAutoConfiguration
import kz.innlab.starter.config.AppleAuthConfig
import kz.innlab.starter.config.AsyncConfig
import kz.innlab.starter.config.AuthCookieProperties
import kz.innlab.starter.config.AuthFlywayConfig
import kz.innlab.starter.config.AuthSecurityProperties
import kz.innlab.starter.config.AuthTokenProperties
import kz.innlab.starter.config.ConsoleFallbackProperties
import kz.innlab.starter.config.CorsProperties
import kz.innlab.starter.config.DeviceTokenProperties
import kz.innlab.starter.config.FirebaseConfig
import kz.innlab.starter.config.GoogleAuthConfig
import kz.innlab.starter.config.GoogleAuthProperties
import kz.innlab.starter.config.JwtIdentityProperties
import kz.innlab.starter.config.LocalAuthConfig
import kz.innlab.starter.config.MailConfig
import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.config.MethodSecurityConfig
import kz.innlab.starter.config.NotificationConfig
import kz.innlab.starter.config.OpenApiConfig
import kz.innlab.starter.config.OtpDeliveryProperties
import kz.innlab.starter.config.ProductionSafetyConfig
import kz.innlab.starter.config.RateLimitProperties
import kz.innlab.starter.config.RsaKeyConfig
import kz.innlab.starter.config.SecurityConfig
import kz.innlab.starter.config.SmsSchedulerConfig
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.config.TelegramConfig
import kz.innlab.starter.config.TelegramGatewayProperties
import kz.innlab.starter.config.TwilioConfig
import kz.innlab.starter.config.VerificationProperties
import org.springframework.boot.autoconfigure.AutoConfigurationPackage
import org.springframework.boot.autoconfigure.AutoConfigureBefore
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration
import org.springframework.context.annotation.Import

/**
 * Configurations of [kz.innlab.starter.AuthAutoConfiguration] that provide notification beans
 * (push, mail history, SMTP/IMAP mail, Firebase). [coreOnlyContextRunner] leaves them out.
 */
val NOTIFICATION_CONFIGURATIONS: Set<Class<*>> = setOf(
    NotificationAutoConfiguration::class.java,
    NotificationConfig::class.java,
    MailConfig::class.java,
    FirebaseConfig::class.java
)

/**
 * [kz.innlab.starter.AuthAutoConfiguration] without [NOTIFICATION_CONFIGURATIONS]. The lists are
 * copies; `CoreWithoutNotificationTest` compares the resulting context with the full starter's and
 * fails when a core bean goes missing.
 *
 * Deliberately not annotated @Configuration: ConsumerApplication scans this package, and would
 * otherwise import it into every consumer @SpringBootTest. @Import alone makes it a configuration
 * class when the runner registers it.
 */
@AutoConfigureBefore(ServletWebSecurityAutoConfiguration::class, CoreDefaultsAutoConfiguration::class)
@AutoConfigurationPackage(basePackages = ["kz.innlab.starter"])
@EnableConfigurationProperties(
    AuthTokenProperties::class,
    VerificationProperties::class,
    TelegramAuthProperties::class,
    GoogleAuthProperties::class,
    DeviceTokenProperties::class,
    RateLimitProperties::class,
    MailProperties::class,
    CorsProperties::class,
    AuthSecurityProperties::class,
    AuthCookieProperties::class,
    JwtIdentityProperties::class,
    ConsoleFallbackProperties::class,
    OtpDeliveryProperties::class,
    TelegramGatewayProperties::class
)
@Import(
    AuthCoreAutoConfiguration::class,
    AuthProvidersAutoConfiguration::class,
    UserAutoConfiguration::class,
    RsaKeyConfig::class,
    SecurityConfig::class,
    AsyncConfig::class,
    AuthFlywayConfig::class,
    OpenApiConfig::class,
    ProductionSafetyConfig::class,
    MethodSecurityConfig::class,
    SmsSchedulerConfig::class,
    TwilioConfig::class,
    TelegramConfig::class,
    GoogleAuthConfig::class,
    AppleAuthConfig::class,
    LocalAuthConfig::class
)
class CoreOnlyAutoConfiguration
