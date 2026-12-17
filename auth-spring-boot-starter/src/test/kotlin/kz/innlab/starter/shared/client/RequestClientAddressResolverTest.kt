package kz.innlab.starter.shared.client

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/** The starter's default: the current request's address, X-Forwarded-For only behind a trusted proxy. */
class RequestClientAddressResolverTest {

    @AfterEach
    fun clearRequest() = RequestContextHolder.resetRequestAttributes()

    private fun inRequest(remoteAddr: String, forwardedFor: String? = null) {
        val request = MockHttpServletRequest().apply {
            this.remoteAddr = remoteAddr
            forwardedFor?.let { addHeader("X-Forwarded-For", it) }
        }
        RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
    }

    @Test
    fun `gives the remote address of the current request`() {
        inRequest("203.0.113.7")
        assertThat(RequestClientAddressResolver(trustForwardedHeaders = false).current()).isEqualTo("203.0.113.7")
    }

    @Test
    fun `ignores X-Forwarded-For unless forwarded headers are trusted`() {
        inRequest("203.0.113.7", forwardedFor = "198.51.100.9")
        assertThat(RequestClientAddressResolver(trustForwardedHeaders = false).current()).isEqualTo("203.0.113.7")
    }

    @Test
    fun `takes the first X-Forwarded-For hop when forwarded headers are trusted`() {
        inRequest("10.0.0.1", forwardedFor = "198.51.100.9, 10.0.0.1")
        assertThat(RequestClientAddressResolver(trustForwardedHeaders = true).current()).isEqualTo("198.51.100.9")
    }

    @Test
    fun `falls back to the remote address when a trusted proxy sent no X-Forwarded-For`() {
        inRequest("10.0.0.1")
        assertThat(RequestClientAddressResolver(trustForwardedHeaders = true).current()).isEqualTo("10.0.0.1")
    }

    @Test
    fun `has no address outside an HTTP request`() {
        assertThat(RequestClientAddressResolver(trustForwardedHeaders = false).current()).isNull()
    }
}
