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
 * A consumer adds its own admin-only path through [AuthorizationRulesCustomizer]. The rule sits
 * ahead of `public-paths`, so the catch-all public path below does not open it. No handler is
 * mapped there: a request that gets past the rules ends in 404.
 */
@SpringBootTest(
    classes = [ConsumerApplication::class, AuthorizationRulesCustomizerTest.ReportRules::class],
    properties = ["app.auth.security.public-paths=/api/v1/**"]
)
@AutoConfigureMockMvc
class AuthorizationRulesCustomizerTest {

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
    fun `a consumer rule is applied ahead of public paths`() {
        mockMvc.perform(get("/api/v1/reports/daily")).andExpect(status().isUnauthorized)
        mockMvc.perform(get("/api/v1/reports/daily").header("Authorization", bearer(Role.USER)))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/api/v1/reports/daily").header("Authorization", bearer(Role.USER, Role.ADMIN)))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `paths outside the consumer rule stay public`() {
        mockMvc.perform(get("/api/v1/elsewhere")).andExpect(status().isNotFound)
    }

    @Test
    fun `the notification rules are applied next to the consumer's`() {
        mockMvc.perform(get("/api/v1/mail/inbox").header("Authorization", bearer(Role.USER)))
            .andExpect(status().isForbidden)
    }
}
