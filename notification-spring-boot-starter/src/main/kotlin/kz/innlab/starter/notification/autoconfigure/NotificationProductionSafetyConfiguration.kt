package kz.innlab.starter.notification.autoconfigure

import kz.innlab.starter.config.ConsoleFallbackProperties
import kz.innlab.starter.config.LegacyConsoleFallbackProperties
import kz.innlab.starter.config.OnProductionProfileCondition
import kz.innlab.starter.notification.security.NotificationProductionSafetyCheck
import kz.innlab.starter.notification.service.MailService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration

/**
 * The notification module's production guard, imported by [NotificationAutoConfiguration] so it
 * comes and goes with the module. Active only under a production profile, like the core's
 * `ProductionSafetyConfig`.
 */
@Configuration(proxyBeanMethods = false)
@Conditional(OnProductionProfileCondition::class)
@EnableConfigurationProperties(ConsoleFallbackProperties::class, LegacyConsoleFallbackProperties::class)
class NotificationProductionSafetyConfiguration {

    @Bean
    @ConditionalOnMissingBean
    fun notificationProductionSafetyCheck(
        mailService: ObjectProvider<MailService>,
        consoleFallbacks: ConsoleFallbackProperties,
        legacyFallbacks: LegacyConsoleFallbackProperties
    ): NotificationProductionSafetyCheck =
        NotificationProductionSafetyCheck(mailService, consoleFallbacks, legacyFallbacks.allowConsoleFallbacks)
}
