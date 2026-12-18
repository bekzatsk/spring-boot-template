package kz.innlab.consumer

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.beans.factory.support.AbstractBeanDefinition
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import javax.sql.DataSource

/**
 * The notification module's own Flyway: its tables live in the `notification` schema, moved there
 * from `auth` by the module's migrations, with a history table of their own.
 *
 * The tests run on H2, where the PostgreSQL migrations cannot run, so in the contexts with Flyway on
 * the beans' `migrate` init method is removed: the beans, their configuration and their ordering are
 * checked, nothing is migrated. The migrations
 * themselves are applied to PostgreSQL 18 by the CI job "Flyway migrations on PostgreSQL".
 */
class NotificationFlywayContractTest {

    private val notificationTables = listOf(
        "device_tokens", "notification_history", "notification_topics",
        "notification_preferences", "mail_history"
    )

    private fun WebApplicationContextRunner.withoutMigrating() = withBean(SkipMigrate::class.java)

    /** Removes `initMethod = "migrate"` from every Flyway bean, before any of them is created. */
    class SkipMigrate : BeanFactoryPostProcessor {
        override fun postProcessBeanFactory(beanFactory: ConfigurableListableBeanFactory) {
            beanFactory.getBeanNamesForType(Flyway::class.java, true, false).forEach {
                (beanFactory.getBeanDefinition(it) as AbstractBeanDefinition).setInitMethodNames()
            }
        }
    }

    @Test
    fun `notification flyway is registered under its name when flyway is enabled`() {
        consumerContextRunner("spring.flyway.enabled=true").withoutMigrating().run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBeanNamesForType(Flyway::class.java))
                .containsExactlyInAnyOrder("authFlyway", "notificationFlyway")
        }
    }

    @Test
    fun `notification flyway is absent when flyway is disabled`() {
        consumerContextRunner("spring.flyway.enabled=false").run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.containsBean("notificationFlyway")).isFalse()
            assertThat(context).doesNotHaveBean(Flyway::class.java)
        }
    }

    @Test
    fun `the core alone has no notification flyway`() {
        coreOnlyContextRunner("spring.flyway.enabled=true").withoutMigrating().run { context ->
            assertThat(context).hasNotFailed()
            assertThat(context.getBeanNamesForType(Flyway::class.java)).containsExactly("authFlyway")
        }
    }

    /**
     * The move needs `auth`'s tables and `auth.users` in place, so it runs after `authFlyway`; JPA
     * uses the moved tables, so the entity manager factory waits for both. The latter comes from
     * Boot's [FlywayAutoConfiguration] — on every consumer's classpath through the core's
     * spring-boot-starter-flyway — whose database-initialization detection makes the entity manager
     * factory depend on every `Flyway` bean, as it does for `authFlyway`.
     */
    @Test
    fun `notification flyway runs after the core's flyway and before jpa`() {
        consumerContextRunner("spring.flyway.enabled=true").withoutMigrating()
            .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration::class.java))
            .run { context ->
            assertThat(context).hasNotFailed()
            val beanFactory = context.beanFactory
            assertThat(beanFactory.getBeanDefinition("notificationFlyway").dependsOn)
                .describedAs("notificationFlyway depends on")
                .contains("authFlyway")
            assertThat(beanFactory.getBeanDefinition("entityManagerFactory").dependsOn)
                .describedAs("entityManagerFactory depends on")
                .contains("authFlyway", "notificationFlyway")
        }
    }

    /**
     * `baselineOnMigrate(false)`: with a baseline, Flyway would mark V1 applied in a non-empty
     * `notification` schema without history, and the tables would silently stay in `auth`.
     */
    @Test
    fun `notification flyway owns its schema, folder and history table and never baselines`() {
        consumerContextRunner("spring.flyway.enabled=true").withoutMigrating().run { context ->
            val configuration = context.getBean("notificationFlyway", Flyway::class.java).configuration
            assertThat(configuration.schemas).containsExactly("notification")
            assertThat(configuration.defaultSchema).isEqualTo("notification")
            assertThat(configuration.locations.map { it.descriptor }).containsExactly("classpath:db/migration-notification")
            assertThat(configuration.table).isEqualTo("flyway_schema_history")
            assertThat(configuration.isCreateSchemas).isTrue()
            assertThat(configuration.isBaselineOnMigrate).isFalse()
        }
    }

    @Test
    fun `the first notification migration moves every notification table out of auth`() {
        val migration = ClassPathResource("db/migration-notification/V1__move_notification_tables_to_own_schema.sql")
        assertThat(migration.exists()).isTrue()
        val sql = migration.inputStream.bufferedReader().readText()
        notificationTables.forEach { table ->
            assertThat(sql).containsIgnoringCase("ALTER TABLE IF EXISTS auth.$table SET SCHEMA notification;")
        }
    }

    @Test
    fun `notification entities are mapped to the notification schema`() {
        consumerContextRunner().run { context ->
            assertThat(context).hasNotFailed()
            val jdbc = JdbcTemplate(context.getBean(DataSource::class.java))
            fun tablesIn(schema: String) = jdbc.queryForList(
                "SELECT LOWER(table_name) FROM information_schema.tables WHERE table_schema = ?",
                String::class.java, schema
            )
            assertThat(tablesIn("NOTIFICATION")).containsAll(notificationTables)
            assertThat(tablesIn("AUTH")).doesNotContainAnyElementsOf(notificationTables).contains("users")
        }
    }
}
