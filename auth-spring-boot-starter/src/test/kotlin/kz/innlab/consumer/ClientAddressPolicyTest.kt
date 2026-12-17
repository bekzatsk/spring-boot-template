package kz.innlab.consumer

import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.context.ApplicationContext
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext

/**
 * With the starter's own ClientAddressResolver the HTTP limits key on the same address as before the
 * port existed, for both values of `app.auth.telegram.trust-forwarded-headers`: the code-send limit
 * on the request's remote address, the Telegram session limit on the first X-Forwarded-For hop only
 * when forwarded headers are trusted.
 */
class ClientAddressPolicyTest {

    private val proxy = "10.0.0.1"

    private fun runner(trust: Boolean) = consumerContextRunner(
        "app.auth.telegram.trust-forwarded-headers=$trust",
        "app.auth.rate-limit.code-send-per-client.max-attempts=2",
        "app.auth.rate-limit.code-send-per-client.window-seconds=3600"
    )

    private fun mockMvc(context: ApplicationContext): MockMvc =
        MockMvcBuilders.webAppContextSetup(context as WebApplicationContext).build()

    private fun requestOtp(mockMvc: MockMvc, phone: String, forwardedFor: String) = mockMvc.perform(
        post("/api/v1/auth/phone/request")
            .with { it.remoteAddr = proxy; it }
            .header("X-Forwarded-For", forwardedFor)
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"phone": "$phone"}""")
    )

    @ParameterizedTest(name = "trust-forwarded-headers={0}")
    @ValueSource(booleans = [false, true])
    fun `the code send limit keys on the remote address, whatever X-Forwarded-For says`(trust: Boolean) {
        runner(trust).run { context ->
            val mockMvc = mockMvc(context)
            requestOtp(mockMvc, "+77003000001", "198.51.100.1").andExpect(status().isOk)
            requestOtp(mockMvc, "+77003000002", "198.51.100.2").andExpect(status().isOk)

            // A fresh X-Forwarded-For per request does not buy a fresh budget.
            requestOtp(mockMvc, "+77003000003", "198.51.100.3").andExpect(status().isTooManyRequests)
        }
    }

    private fun telegramSessionAddress(context: ApplicationContext): String? {
        val body = mockMvc(context).perform(
            post("/api/v1/auth/telegram/init")
                .with { it.remoteAddr = proxy; it }
                .header("X-Forwarded-For", "198.51.100.9, $proxy")
        ).andExpect(status().isCreated).andReturn().response.contentAsString
        val sessionId = Regex("\"sessionId\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]
        return context.getBean(TelegramAuthSessionRepository::class.java).findBySessionId(sessionId)?.ipAddress
    }

    @Test
    fun `a Telegram session keys on the remote address unless forwarded headers are trusted`() {
        runner(trust = false).run { context -> assertThat(telegramSessionAddress(context)).isEqualTo(proxy) }
    }

    @Test
    fun `a Telegram session keys on the first X-Forwarded-For hop when forwarded headers are trusted`() {
        runner(trust = true).run { context -> assertThat(telegramSessionAddress(context)).isEqualTo("198.51.100.9") }
    }
}
