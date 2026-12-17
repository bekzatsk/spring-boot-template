package kz.innlab.starter.shared.client

import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/**
 * The starter's default [ClientAddressResolver]: the remote address of the current HTTP request,
 * null outside one (see [ClientAddressResolver] for what that means for the limits).
 *
 * `X-Forwarded-For` is client-controlled: honouring it without a trusted reverse proxy lets any
 * caller dodge every per-client limit with a spoofed header. Its first hop is used only when
 * [trustForwardedHeaders] is set (`app.auth.telegram.trust-forwarded-headers`), for deployments
 * behind a proxy that overwrites the header; without the header the remote address is used.
 */
open class RequestClientAddressResolver(private val trustForwardedHeaders: Boolean) : ClientAddressResolver {

    override fun current(): String? {
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
            ?: return null
        if (trustForwardedHeaders) {
            request.getHeader("X-Forwarded-For")?.split(",")?.firstOrNull()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        return request.remoteAddr
    }
}
