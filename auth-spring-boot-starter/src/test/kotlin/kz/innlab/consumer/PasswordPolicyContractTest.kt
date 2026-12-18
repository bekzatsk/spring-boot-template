package kz.innlab.consumer

import kz.innlab.starter.shared.password.LengthPasswordPolicy
import kz.innlab.starter.shared.password.PasswordPolicy
import kz.innlab.starter.shared.password.PasswordPolicyViolationException
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext

/**
 * `PasswordPolicy` is a port: a consumer's bean (here a breached-password list) replaces the
 * length policy, and the starter's password flows ask the consumer's bean, not the default.
 */
class PasswordPolicyContractTest {

    @Configuration(proxyBeanMethods = false)
    class BreachedPasswordsConfig {
        @Bean
        fun breachedPasswordPolicy(): PasswordPolicy = PasswordPolicy { raw ->
            if (raw == "password123456") throw PasswordPolicyViolationException("This password appeared in a data breach")
        }
    }

    @Test
    fun `the default policy is the length policy`() {
        consumerContextRunner().run { context ->
            assertThat(context.getBean("passwordPolicy")).isInstanceOf(LengthPasswordPolicy::class.java)
        }
    }

    @Test
    fun `a consumer's policy replaces the default one and is applied`() {
        consumerContextRunner().withUserConfiguration(BreachedPasswordsConfig::class.java).run { context ->
            assertThat(context).doesNotHaveBean("passwordPolicy")
            assertThat(context.getBeansOfType(PasswordPolicy::class.java).keys).containsExactly("breachedPasswordPolicy")

            val mockMvc = MockMvcBuilders.webAppContextSetup(context as WebApplicationContext).build()
            fun register(email: String, password: String) = mockMvc.perform(
                post("/api/v1/auth/local/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email": "$email", "password": "$password"}""")
            )
            register("breached@example.com", "password123456").andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.message", containsString("data breach")))
            // Nine characters: the default would refuse them, the consumer's policy does not.
            register("short@example.com", "Abcdefg12").andExpect(status().isCreated)
        }
    }
}
