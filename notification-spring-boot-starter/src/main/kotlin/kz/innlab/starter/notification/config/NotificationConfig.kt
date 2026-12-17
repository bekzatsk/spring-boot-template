package kz.innlab.starter.notification.config

import kz.innlab.starter.notification.service.ConsolePushService
import kz.innlab.starter.notification.service.FirebasePushService
import kz.innlab.starter.notification.service.PushService
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The [PushService] port: Firebase when `app.firebase.enabled=true`, the console fallback otherwise,
 * and a consumer's own bean over both.
 *
 * Firebase sits in a member class on purpose: member classes are processed before the enclosing
 * class's @Bean methods, so `firebasePushService` is registered (or not) before the console
 * default checks for a [PushService]. Declared side by side, the console default came first, both
 * were registered, and the dispatcher's `pushService` parameter resolved by name to the console one:
 * push never reached FCM.
 */
@Configuration(proxyBeanMethods = false)
class NotificationConfig {

    @ConditionalOnProperty(name = ["app.firebase.enabled"], havingValue = "true")
    class FirebasePushConfiguration {

        @Bean
        @ConditionalOnMissingBean(PushService::class)
        fun firebasePushService(): FirebasePushService = FirebasePushService()
    }

    @Bean
    @ConditionalOnMissingBean(PushService::class)
    fun pushService(): PushService = ConsolePushService()
}
