package kz.innlab.starter.user.service

import java.util.UUID

/**
 * Port for dropping every push-device registration of a user, so the user module does not depend
 * on whatever keeps those registrations — the same shape as [RefreshTokenRevoker]. The notification
 * module implements it with its device-token service; without that module the core registers
 * [NoOpDeviceRegistrationRevoker]. A consumer's own bean replaces either.
 */
fun interface DeviceRegistrationRevoker {
    fun revokeAllFor(userId: UUID)
}
