package kz.innlab.starter.user.service

import java.util.UUID

/**
 * Default [DeviceRegistrationRevoker] for an application without the notification module: with no
 * push devices registered there is nothing to revoke. Declared by `CoreDefaultsAutoConfiguration`
 * only when no other implementation exists, so the notification module's device-token service —
 * or a consumer's own bean — takes its place.
 */
class NoOpDeviceRegistrationRevoker : DeviceRegistrationRevoker {
    override fun revokeAllFor(userId: UUID) = Unit
}
