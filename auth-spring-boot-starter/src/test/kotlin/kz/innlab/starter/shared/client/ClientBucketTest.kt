package kz.innlab.starter.shared.client

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The per-client send limit keys IPv6 on its /64, so rotating addresses inside it does not help. */
class ClientBucketTest {

    @Test
    fun `addresses in one IPv6 slash 64 share a bucket`() {
        val a = ClientAddresses.bucket("2001:db8:1:2:aaaa::1")
        val b = ClientAddresses.bucket("2001:db8:1:2:ffff:ffff:ffff:fffe")
        val other = ClientAddresses.bucket("2001:db8:1:3::1")

        assertThat(a).isEqualTo(b)
        assertThat(a).isNotEqualTo(other)
    }

    @Test
    fun `IPv4 and unparsable values are kept as they are`() {
        assertThat(ClientAddresses.bucket("203.0.113.7")).isEqualTo("203.0.113.7")
        assertThat(ClientAddresses.bucket("not-an-address")).isEqualTo("not-an-address")
    }
}
