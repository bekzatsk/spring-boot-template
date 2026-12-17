package kz.innlab.starter.notification.service

import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.MessagingErrorCode
import kz.innlab.starter.notification.model.NotificationHistory
import kz.innlab.starter.notification.model.NotificationStatus
import kz.innlab.starter.notification.model.PushTargetType
import kz.innlab.starter.notification.repository.NotificationHistoryRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.UUID

@Service
class NotificationDispatcher(
    private val pushService: PushService,
    private val notificationHistoryRepository: NotificationHistoryRepository,
    private val deviceTokenService: DeviceTokenService
) {

    companion object {
        private val logger = LoggerFactory.getLogger(NotificationDispatcher::class.java)
    }

    /**
     * Delivers [job] and records the outcome. Synchronous: call it from a [PushJobPublisher]'s
     * worker, such as a broker listener; the default publisher already runs it off the request
     * thread.
     */
    fun dispatch(job: PushJob) = when (job) {
        is PushJob.ToTarget -> dispatchToToken(job.historyId, job.target, job.title, job.body, job.data)
        is PushJob.Multicast -> dispatchMulticast(job.historyId, job.targets, job.title, job.body, job.data)
        is PushJob.ToTopic -> dispatchToTopic(job.historyId, job.topic, job.title, job.body, job.data)
    }

    // Not @Transactional: the FCM round-trip must not pin a pooled connection to an open
    // transaction. The history row is read and saved in short transactions of their own.
    fun dispatchToToken(historyId: UUID, target: PushTarget, title: String, body: String, data: Map<String, String>) {
        val history = notificationHistoryRepository.findById(historyId).orElse(null)
            ?: return logger.warn("Notification history {} disappeared before dispatch; skipping", historyId)
        try {
            when (target.type) {
                PushTargetType.TOKEN -> pushService.sendToToken(target.value, title, body, data)
                PushTargetType.FID -> pushService.sendToFid(target.value, title, body, data)
            }
            history.status = NotificationStatus.SENT
        } catch (e: Exception) {
            logger.error("Failed to dispatch notification {}: {}", historyId, e.message)
            if (e is FirebaseMessagingException) {
                val errorCode = e.messagingErrorCode
                if (errorCode == MessagingErrorCode.UNREGISTERED || errorCode == MessagingErrorCode.INVALID_ARGUMENT) {
                    deviceTokenService.cleanupStaleTokens(listOf(target.value))
                }
            }
            history.status = NotificationStatus.FAILED
        } finally {
            saveQuietly(history)
        }
    }

    fun dispatchMulticast(historyId: UUID, targets: List<PushTarget>, title: String, body: String, data: Map<String, String>) {
        val history = notificationHistoryRepository.findById(historyId).orElse(null)
            ?: return logger.warn("Notification history {} disappeared before dispatch; skipping", historyId)
        try {
            // Token-only sends keep going through sendMulticast, so a PushService written before
            // FIDs existed handles them as it always did.
            val staleTokens = if (targets.all { it.type == PushTargetType.TOKEN }) {
                pushService.sendMulticast(targets.map { it.value }, title, body, data)
            } else {
                pushService.sendMulticastToTargets(targets, title, body, data)
            }
            deviceTokenService.cleanupStaleTokens(staleTokens)
            history.status = NotificationStatus.SENT
        } catch (e: Exception) {
            logger.error("Failed to dispatch multicast notification {}: {}", historyId, e.message)
            history.status = NotificationStatus.FAILED
        } finally {
            saveQuietly(history)
        }
    }

    fun dispatchToTopic(historyId: UUID, topic: String, title: String, body: String, data: Map<String, String>) {
        val history = notificationHistoryRepository.findById(historyId).orElse(null)
            ?: return logger.warn("Notification history {} disappeared before dispatch; skipping", historyId)
        try {
            pushService.sendToTopic(topic, title, body, data)
            history.status = NotificationStatus.SENT
        } catch (e: Exception) {
            logger.error("Failed to dispatch topic notification {}: {}", historyId, e.message)
            history.status = NotificationStatus.FAILED
        } finally {
            saveQuietly(history)
        }
    }

    private fun saveQuietly(history: NotificationHistory) {
        try {
            notificationHistoryRepository.save(history)
        } catch (e: Exception) {
            logger.warn("Could not record notification status for {}: {}", history.id, e.message)
        }
    }
}
