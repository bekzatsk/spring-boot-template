package kz.innlab.starter.shared.client

import java.net.Inet6Address
import java.net.InetAddress

/** Helpers for keying limits on a client address. */
object ClientAddresses {

    /** The first hop of an `X-Forwarded-For` value — the client a trusted proxy saw; null if empty. */
    fun firstForwardedHop(header: String?): String? =
        header?.split(",")?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The rate-limit bucket of [address]. IPv6 clients are bucketed by /64: one subscriber normally
     * gets a whole /64, so keying on the full address let a client use a fresh address per request
     * and never hit the limit. IPv4 addresses and unparsable values are used as they are.
     */
    fun bucket(address: String): String {
        val parsed = runCatching { InetAddress.ofLiteral(address) }.getOrNull() ?: return address
        if (parsed !is Inet6Address) return address
        return parsed.address.copyOf(8).joinToString(":", postfix = "::/64") { "%02x".format(it) }
    }
}
