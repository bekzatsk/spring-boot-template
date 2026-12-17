package kz.innlab.starter.shared.client

import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/**
 * The starter's default [ClientAddressResolver]: the remote address of the current HTTP request,
 * null outside one (see [ClientAddressResolver] for what that means for the limits).
 *
 * `X-Forwarded-For` is client-controlled: honouring it without a trusted reverse proxy lets any
 * caller dodge every per-client limit with a spoofed header. Its first hop is used only when
 * [trustForwardedHeaders] is set, for deployments behind a proxy that overwrites the header; without
 * the header the remote address is used. The starter's own bean does not set it: the code-send limit
 * has always keyed on the remote address (`server.forward-headers-strategy` behind a proxy), and
 * `app.auth.telegram.trust-forwarded-headers` applies to the Telegram session limit only, in
 * `TelegramAuthController`. Declare `RequestClientAddressResolver(true)` to trust the header everywhere.
 */
open class RequestClientAddressResolver(private val trustForwardedHeaders: Boolean = false) : ClientAddressResolver {

    override fun current(): String? {
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
            ?: return null
        if (trustForwardedHeaders) {
            ClientAddresses.firstForwardedHop(request.getHeader("X-Forwarded-For"))?.let { return it }
        }
        return request.remoteAddr
    }
}
