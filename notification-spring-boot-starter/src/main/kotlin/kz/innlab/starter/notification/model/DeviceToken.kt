package kz.innlab.starter.notification.model

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import kz.innlab.starter.shared.model.BaseEntity
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "device_tokens", schema = "notification")
class DeviceToken(
    @Column(name = "user_id", nullable = false)
    val userId: UUID,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var platform: Platform,

    @Column(name = "fcm_token", nullable = false, unique = true)
    var fcmToken: String,

    @Column(name = "device_id", nullable = false)
    val deviceId: String,

    /** Whether [fcmToken] holds a registration token or a Firebase Installation ID. */
    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 16)
    var targetType: PushTargetType = PushTargetType.TOKEN
) : BaseEntity() {

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now()

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
}
