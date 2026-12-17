package kz.innlab.starter.notification.service

/**
 * Thrown by a [PushService] single send when the provider reports that [target] (a device token or
 * installation ID) is dead. [NotificationDispatcher] then removes its registration.
 *
 * The message is fixed: neither [target] nor the text of the cause goes into it, because messages
 * end up in logs and a provider's error text may carry tokens or credentials.
 */
class StalePushTargetException(
    val target: String,
    cause: Throwable? = null
) : RuntimeException("Push target is stale", cause)
