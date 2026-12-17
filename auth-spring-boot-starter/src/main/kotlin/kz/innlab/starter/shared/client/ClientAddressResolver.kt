package kz.innlab.starter.shared.client

/**
 * The address of the client on whose behalf the current work runs — the key of the per-client
 * limits (code sends in `VerificationCodeService`, Telegram login sessions).
 *
 * The starter's default, [RequestClientAddressResolver], reads the current HTTP request. Outside a
 * request — a scheduled job, a message listener, a consumer calling a service directly — it has no
 * address and returns null, and the per-client limits then do not apply to that work; the other
 * limits (per identifier, per purpose) still do. A consumer that knows the client in such places,
 * or that finds it elsewhere than the request (a header its own gateway sets), declares its own
 * bean of this type and the starter's default gives way.
 *
 * Behind a reverse proxy, `server.forward-headers-strategy` remains the main way to get the real
 * client address: it rewrites the request's remote address before anything here reads it.
 */
fun interface ClientAddressResolver {

    /** The current client's address as given (IPv6 is not grouped here, see [ClientAddresses.bucket]); null if unknown. */
    fun current(): String?
}
