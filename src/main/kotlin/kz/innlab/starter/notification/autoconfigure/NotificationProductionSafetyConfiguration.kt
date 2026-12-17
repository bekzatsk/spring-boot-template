package kz.innlab.starter.notification.autoconfigure

import kz.innlab.starter.config.ConsoleFallbackProperties
import kz.innlab.starter.config.OnProductionProfileCondition
import kz.innlab.starter.notification.security.NotificationProductionSafetyCheck
import kz.innlab.starter.notification.service.MailService
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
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
@EnableConfigurationProperties(ConsoleFallbackProperties::class)
class NotificationProductionSafetyConfiguration {

    @Bean
    @ConditionalOnMissingBean
    fun notificationProductionSafetyCheck(
        mailService: ObjectProvider<MailService>,
        consoleFallbacks: ConsoleFallbackProperties,
        @Value("\${app.security.allow-console-fallbacks:false}") allowConsoleFallbacks: Boolean
    ): NotificationProductionSafetyCheck =
        NotificationProductionSafetyCheck(mailService, consoleFallbacks, allowConsoleFallbacks)
}
