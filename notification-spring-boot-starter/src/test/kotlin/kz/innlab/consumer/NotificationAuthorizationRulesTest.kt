package kz.innlab.consumer

import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.config.AuthorizationRulesCustomizer
import kz.innlab.starter.user.model.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * The notification module's admin-only rules are an [AuthorizationRulesCustomizer] like a
 * consumer's own: both apply, ahead of the catch-all public path below. The consumer rule on its
 * own is covered by `AuthorizationRulesCustomizerTest` in auth-spring-boot-starter.
 */
@SpringBootTest(
    classes = [ConsumerApplication::class, NotificationAuthorizationRulesTest.ReportRules::class],
    properties = ["app.auth.security.public-paths=/api/v1/**"]
)
@AutoConfigureMockMvc
class NotificationAuthorizationRulesTest {

    @TestConfiguration(proxyBeanMethods = false)
    class ReportRules {
        @Bean
        fun reportRules() = AuthorizationRulesCustomizer { rules ->
            rules.authorize("/api/v1/reports/**", rules.hasRole("ADMIN"))
        }
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var tokenService: TokenService

    private fun bearer(vararg roles: Role) =
        "Bearer ${tokenService.generateAccessToken(UUID.randomUUID(), roles.toSet())}"

    @Test
    fun `the notification rules are applied next to the consumer's`() {
        mockMvc.perform(get("/api/v1/mail/inbox").header("Authorization", bearer(Role.USER)))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/api/v1/reports/daily").header("Authorization", bearer(Role.USER)))
            .andExpect(status().isForbidden)
    }
}
