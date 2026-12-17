package kz.innlab.starter.user.service

import java.util.UUID

/**
 * Default [DeviceRegistrationRevoker] for an application without the notification module: with no
 * push devices registered there is nothing to revoke. The notification module's
 * [kz.innlab.starter.notification.service.DeviceTokenService] replaces it when present.
 */
class NoOpDeviceRegistrationRevoker : DeviceRegistrationRevoker {
    override fun revokeAllFor(userId: UUID) = Unit
}
