package kz.innlab.starter.notification.service

import kz.innlab.starter.notification.model.NotificationChannel
import kz.innlab.starter.notification.model.NotificationHistory
import kz.innlab.starter.notification.model.NotificationType
import kz.innlab.starter.notification.repository.NotificationHistoryRepository
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class NotificationService(
    private val notificationHistoryRepository: NotificationHistoryRepository,
    private val pushJobPublisher: PushJobPublisher,
    private val notificationPreferenceService: NotificationPreferenceService,
    private val deviceTokenService: DeviceTokenService,
    private val topicService: TopicService,
    private val afterCommitRunner: AfterCommitRunner
) {

    @Transactional
    fun sendToToken(userId: UUID, token: String, title: String, body: String, data: Map<String, String>): UUID? {
        val target = deviceTokenService.resolveOwnedTargets(userId, listOf(token)).single()
        if (!notificationPreferenceService.isChannelEnabled(userId, NotificationChannel.PUSH)) {
            return null
        }

        val history = saveHistory(userId, NotificationType.SINGLE, token, title, body, data)
        publishAfterCommit(PushJob.ToTarget(history.id, target, title, body, data))
        return history.id
    }

    @Transactional
    fun sendMulticast(userId: UUID, tokens: List<String>, title: String, body: String, data: Map<String, String>): UUID? {
        // Before the ownership query: an oversized list must not cost a database round-trip.
        require(tokens.size <= MAX_MULTICAST_TOKENS) { "Maximum $MAX_MULTICAST_TOKENS tokens per multicast" }
        val targets = deviceTokenService.resolveOwnedTargets(userId, tokens)
        if (!notificationPreferenceService.isChannelEnabled(userId, NotificationChannel.PUSH)) {
            return null
        }

        val history = saveHistory(userId, NotificationType.MULTICAST, tokens.joinToString(","), title, body, data)
        publishAfterCommit(PushJob.Multicast(history.id, targets, title, body, data))
        return history.id
    }

    @Transactional
    fun sendToTopic(userId: UUID, topic: String, title: String, body: String, data: Map<String, String>): UUID? {
        // Here, not only in the controller: a consumer calling the service must not broadcast to
        // a topic that does not exist.
        topicService.validateTopicExists(topic)
        if (!notificationPreferenceService.isChannelEnabled(userId, NotificationChannel.PUSH)) {
            return null
        }

        val history = saveHistory(userId, NotificationType.TOPIC, topic, title, body, data)
        publishAfterCommit(PushJob.ToTopic(history.id, topic, title, body, data))
        return history.id
    }

    private fun saveHistory(
        userId: UUID,
        type: NotificationType,
        target: String,
        title: String,
        body: String,
        data: Map<String, String>
    ): NotificationHistory {
        val history = NotificationHistory(userId, type, target, title, body)
        history.data = data.toString()
        return notificationHistoryRepository.save(history)
    }

    /**
     * After commit: the job's worker re-reads the history row by id and must not race an
     * uncommitted insert, and a broker must never carry a job for a rolled-back request.
     */
    private fun publishAfterCommit(job: PushJob) {
        afterCommitRunner.run { pushJobPublisher.publish(job) }
    }

    fun getHistory(userId: UUID, cursor: UUID?, size: Int): List<NotificationHistory> {
        val pageable = PageRequest.of(0, size)
        return if (cursor == null) {
            notificationHistoryRepository.findByUserIdLatest(userId, pageable)
        } else {
            notificationHistoryRepository.findByUserIdBeforeCursor(userId, cursor, pageable)
        }
    }

    private companion object {
        /** FCM's limit for one multicast. */
        const val MAX_MULTICAST_TOKENS = 500
    }
}
