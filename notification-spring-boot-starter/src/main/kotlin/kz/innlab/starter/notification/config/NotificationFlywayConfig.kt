package kz.innlab.starter.notification.config

import org.flywaydb.core.Flyway
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.DependsOn
import javax.sql.DataSource

/**
 * The notification module's own Flyway: schema `notification`, migrations in
 * `classpath:db/migration-notification`, history in `notification.flyway_schema_history`.
 *
 * The notification tables are created in `auth` by the core's released migrations (V3, V4, V10,
 * V14, V18), which cannot change; this module's V1 moves them into `notification`. An application
 * without the module keeps the empty tables in `auth`.
 *
 * Ordering:
 * - after `authFlyway` (`@DependsOn`): the tables to move and `auth.users`, which they reference,
 *   must exist first;
 * - before JPA: Boot's database-initialization detection makes the entity manager factory depend
 *   on every `Flyway` bean, this one included, as it does for `authFlyway`.
 *
 * `baselineOnMigrate(false)`, unlike the core: a baseline in a non-empty `notification` schema
 * without history would mark V1 applied, and the tables would silently stay in `auth`. Flyway
 * refuses to start instead.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(Flyway::class)
@ConditionalOnProperty("spring.flyway.enabled", havingValue = "true", matchIfMissing = true)
class NotificationFlywayConfig {

    @Bean(initMethod = "migrate")
    @DependsOn("authFlyway")
    fun notificationFlyway(dataSource: DataSource): Flyway = Flyway.configure()
        .dataSource(dataSource)
        .schemas("notification")
        .defaultSchema("notification")
        .locations("classpath:db/migration-notification")
        .table("flyway_schema_history")
        .createSchemas(true)
        .baselineOnMigrate(false)
        .load()
}
