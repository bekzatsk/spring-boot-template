package kz.innlab.starter.notification.service

/**
 * Thrown by a [PushService] single send when the provider reports that [target] (a device token or
 * installation ID) is dead. [NotificationDispatcher] then removes its registration.
 *
 * The message deliberately leaves [target] out: it belongs to a user, and messages end up in logs.
 */
class StalePushTargetException(
    val target: String,
    cause: Throwable? = null
) : RuntimeException("Push target is stale" + cause?.message?.let { ": $it" }.orEmpty(), cause)
