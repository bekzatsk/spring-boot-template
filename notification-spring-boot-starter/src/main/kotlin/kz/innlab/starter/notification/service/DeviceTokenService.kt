package kz.innlab.starter.notification.service

import kz.innlab.starter.user.service.DeviceRegistrationRevoker
import kz.innlab.starter.notification.model.DeviceToken
import kz.innlab.starter.notification.model.Platform
import kz.innlab.starter.notification.model.PushTargetType
import kz.innlab.starter.notification.repository.DeviceTokenRepository
import org.slf4j.LoggerFactory
import kz.innlab.starter.notification.config.DeviceTokenProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import kz.innlab.starter.shared.error.ForbiddenOperationException
import java.util.UUID

@Service
class DeviceTokenService(
    private val deviceTokenRepository: DeviceTokenRepository,
    private val deviceTokenProperties: DeviceTokenProperties
) : DeviceRegistrationRevoker {

    companion object {
        private val logger = LoggerFactory.getLogger(DeviceTokenService::class.java)
    }

    @Transactional
    fun register(
        userId: UUID,
        platform: Platform,
        fcmToken: String,
        deviceId: String,
        targetType: PushTargetType = PushTargetType.TOKEN
    ): DeviceToken {
        val existing = deviceTokenRepository.findByUserIdAndDeviceId(userId, deviceId)

        // A token is one app install; whoever registers it last owns it. Leaving the previous
        // registration in place would let its user keep pushing to this device.
        val previousHolder = deviceTokenRepository.findByFcmToken(fcmToken)
        if (previousHolder != null && previousHolder.id != existing?.id) {
            deviceTokenRepository.delete(previousHolder)
            // Hibernate flushes inserts before deletes; without this the unique index rejects the save.
            deviceTokenRepository.flush()
        }

        if (existing != null) {
            existing.fcmToken = fcmToken
            existing.platform = platform
            existing.targetType = targetType
            existing.updatedAt = Instant.now()
            return deviceTokenRepository.save(existing)
        }

        val count = deviceTokenRepository.countByUserId(userId)
        if (count >= deviceTokenProperties.maxPerUser) {
            throw IllegalStateException("Maximum device tokens (${deviceTokenProperties.maxPerUser}) reached for user")
        }

        val token = DeviceToken(userId, platform, fcmToken, deviceId, targetType)
        return deviceTokenRepository.save(token)
    }

    /** Drops every device of [userId]; see [DeviceRegistrationRevoker]. */
    @Transactional
    override fun revokeAllFor(userId: UUID) {
        deviceTokenRepository.deleteByUserId(userId)
    }

    @Transactional
    fun deleteByDeviceId(userId: UUID, deviceId: String) {
        val existing = deviceTokenRepository.findByUserIdAndDeviceId(userId, deviceId)
        if (existing != null) {
            deviceTokenRepository.delete(existing)
        }
    }

    @Transactional
    fun deleteAllByUser(userId: UUID) {
        deviceTokenRepository.deleteByUserId(userId)
    }

    fun listByUser(userId: UUID): List<DeviceToken> {
        return deviceTokenRepository.findByUserId(userId)
    }

    @Transactional
    fun cleanupStaleTokens(staleTokens: List<String>) {
        if (staleTokens.isNotEmpty()) {
            deviceTokenRepository.deleteAllByFcmTokenIn(staleTokens)
            logger.info("Cleaned up {} stale FCM tokens", staleTokens.size)
        }
    }

    /**
     * Resolves [tokens] to push targets, refusing any that is not registered to [userId]: a caller
     * may only push to their own devices, or any signed-in user could send app-branded
     * notifications to arbitrary victims. The registration also says whether each identifier is a
     * registration token or an FID. The one ownership check for sending and for topic subscriptions.
     */
    fun resolveOwnedTargets(userId: UUID, tokens: List<String>): List<PushTarget> {
        val owned = deviceTokenRepository.findByUserId(userId).associate { it.fcmToken to it.targetType }
        return tokens.map { token ->
            val type = owned[token]
                ?: throw ForbiddenOperationException("One or more tokens are not registered to the current user")
            PushTarget(token, type)
        }
    }
}
