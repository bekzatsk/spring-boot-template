package kz.innlab.consumer

import com.google.firebase.FirebaseApp
import kz.innlab.starter.AuthAutoConfiguration
import kz.innlab.starter.autoconfigure.CoreDefaultsAutoConfiguration
import org.mockito.Mockito.mock
import java.security.KeyPair
import java.security.KeyPairGenerator
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.context.annotation.ImportCandidates
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.context.ApplicationContextInitializer
import org.springframework.context.ConfigurableApplicationContext

/**
 * A context assembled the way a consumer application assembles it: the starter's auto-configuration
 * plus the Boot auto-configurations it builds on, and nothing else.
 *
 * There is deliberately no `@SpringBootApplication` over `kz.innlab.starter` here. The test suite's
 * own `AuthStarterApplication` scans that package, so any bean the auto-configuration forgets to
 * declare is still created for `@SpringBootTest` — which is how cookie mode could break in 0.1.0
 * with 174 green tests. A consumer application lives in a different package and gets no such
 * backfill; this runner reproduces that position.
 */
fun consumerContextRunner(vararg properties: String): WebApplicationContextRunner =
    baseRunner(starterAutoConfigurations())
        .withPropertyValues(*properties)

/**
 * The core alone — [AuthAutoConfiguration] and [CoreDefaultsAutoConfiguration] without the
 * notification module's auto-configuration — as it will run once notification is a separate
 * artifact. Proves the core runs on its own default ports.
 */
fun coreOnlyContextRunner(vararg properties: String): WebApplicationContextRunner =
    baseRunner(listOf(AuthAutoConfiguration::class.java, CoreDefaultsAutoConfiguration::class.java))
        .withPropertyValues(*properties)

/**
 * The starter's auto-configurations exactly as a consumer application receives them: the
 * `kz.innlab.starter` entries of `META-INF/spring/…AutoConfiguration.imports`. A configuration
 * missing from that file is missing here too.
 */
fun starterAutoConfigurations(): List<Class<*>> =
    ImportCandidates.load(AutoConfiguration::class.java, AuthAutoConfiguration::class.java.classLoader)
        .candidates
        .filter { it.startsWith("kz.innlab.starter.") }
        .map { Class.forName(it) }

/**
 * Firebase beans need a `FirebaseApp`, and the starter's own builds one from
 * FIREBASE_CREDENTIALS_JSON in the environment. Supplying it here is what lets a test reach
 * `FirebasePushService` — and it works only because `FirebaseConfig.firebaseApp` is
 * `@ConditionalOnMissingBean`.
 */
fun WebApplicationContextRunner.withStubFirebaseApp(): WebApplicationContextRunner =
    withBean(FirebaseApp::class.java, { mock(FirebaseApp::class.java) })

/**
 * A production context, named `live` so application-prod.yaml stays out, with every guard of the
 * core satisfied. The signing key is supplied as a bean instead of a keystore. Beans registered
 * only under a production profile (`productionSafetyGuard`, `notificationProductionSafetyCheck`)
 * are pinned from here.
 */
fun WebApplicationContextRunner.inProduction(vararg properties: String): WebApplicationContextRunner =
    withPropertyValues(
        "spring.profiles.active=live",
        "app.security.production-profiles=live",
        "app.security.jwt.issuer=https://auth.example.test",
        "app.security.jwt.audience=example-api",
        "app.auth.telegram.enabled=false",
        *properties
    ).withBean(KeyPair::class.java, { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() })

private fun baseRunner(starter: List<Class<*>>): WebApplicationContextRunner = WebApplicationContextRunner()
    .withInitializer(
        ConfigDataApplicationContextInitializer()
            as ApplicationContextInitializer<ConfigurableApplicationContext>
    )
    .withConfiguration(
        AutoConfigurations.of(
            DataSourceAutoConfiguration::class.java,
            DataSourceTransactionManagerAutoConfiguration::class.java,
            TransactionAutoConfiguration::class.java,
            HibernateJpaAutoConfiguration::class.java,
            DataJpaRepositoriesAutoConfiguration::class.java,
            JacksonAutoConfiguration::class.java,
            ValidationAutoConfiguration::class.java,
            TaskExecutionAutoConfiguration::class.java,
            SecurityAutoConfiguration::class.java,
            ServletWebSecurityAutoConfiguration::class.java,
            SecurityFilterAutoConfiguration::class.java,
            WebMvcAutoConfiguration::class.java,
            *starter.toTypedArray()
        )
    )
