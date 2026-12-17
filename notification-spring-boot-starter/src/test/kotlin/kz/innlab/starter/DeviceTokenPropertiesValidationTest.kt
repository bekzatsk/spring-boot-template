package kz.innlab.starter

import kz.innlab.starter.notification.config.DeviceTokenProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration
import org.springframework.context.annotation.Configuration

/**
 * The notification module's half of `ConfigurationPropertiesValidationTest`: its settings bind
 * with their defaults and a nonsensical value fails at startup.
 */
class DeviceTokenPropertiesValidationTest {

    @Configuration
    @EnableConfigurationProperties(DeviceTokenProperties::class)
    class PropertiesConfig

    private fun runner() = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration::class.java))
        .withUserConfiguration(PropertiesConfig::class.java)

    @Test
    fun `defaults bind without any explicit configuration`() {
        runner().run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBean(DeviceTokenProperties::class.java).maxPerUser).isEqualTo(5)
        }
    }

    @Test
    fun `a zero device token cap fails startup`() {
        runner().withPropertyValues("app.notification.token.max-per-user=0").run { context ->
            assertThat(context).hasFailed()
        }
    }
}
