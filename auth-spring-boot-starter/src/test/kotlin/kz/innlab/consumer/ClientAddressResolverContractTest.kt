package kz.innlab.consumer

import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import kz.innlab.starter.authentication.service.VerificationCodeService
import kz.innlab.starter.shared.client.ClientAddressResolver
import kz.innlab.starter.shared.ratelimit.RateLimitExceededException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

/**
 * The client address behind the per-client limits comes from one replaceable bean. A consumer whose
 * address lives elsewhere (a header its gateway sets, a job that knows on whose behalf it runs)
 * declares its own [ClientAddressResolver], and both the code-send limit and the Telegram session
 * limit are charged to that address — here outside any HTTP request, where the default has none.
 */
class ClientAddressResolverContractTest {

    private val consumerAddress = "198.51.100.42"

    @Test
    fun `the code send limit is charged to the address of the consumer's resolver`() {
        consumerContextRunner(
            "app.auth.rate-limit.code-send-per-client.max-attempts=2",
            "app.auth.rate-limit.code-send-per-client.window-seconds=3600"
        )
            .withBean(ClientAddressResolver::class.java, { ClientAddressResolver { consumerAddress } })
            .run { context ->
                val codes = context.getBean(VerificationCodeService::class.java)
                codes.createCode("+77002000001", VerificationPurpose.PHONE_LOGIN)
                codes.createCode("+77002000002", VerificationPurpose.PHONE_LOGIN)

                // Different numbers, no HTTP request: only the resolver's address ties them together.
                assertThatThrownBy { codes.createCode("+77002000003", VerificationPurpose.PHONE_LOGIN) }
                    .isInstanceOf(RateLimitExceededException::class.java)
            }
    }

    @Test
    fun `a Telegram login session is opened for the address of the consumer's resolver`() {
        consumerContextRunner()
            .withBean(ClientAddressResolver::class.java, { ClientAddressResolver { consumerAddress } })
            .run { context ->
                val mockMvc = MockMvcBuilders.webAppContextSetup(context).build()
                val body = mockMvc.perform(post("/api/v1/auth/telegram/init").with { it.remoteAddr = "203.0.113.7"; it })
                    .andExpect(status().isCreated)
                    .andReturn().response.contentAsString
                val sessionId = Regex("\"sessionId\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]

                val session = context.getBean(TelegramAuthSessionRepository::class.java).findBySessionId(sessionId)
                assertThat(session?.ipAddress).isEqualTo(consumerAddress)
            }
    }

    @Test
    fun `the starter's own resolver gives way to the consumer's`() {
        consumerContextRunner()
            .withBean("myAddresses", ClientAddressResolver::class.java, { ClientAddressResolver { consumerAddress } })
            .run { context ->
                assertThat(context.getBeansOfType(ClientAddressResolver::class.java).keys).containsExactly("myAddresses")
            }
    }
}
