package kz.innlab.starter.notification.service

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo
import java.util.UUID

/**
 * One unit of push work: everything [NotificationDispatcher] needs to deliver a notification and
 * record the outcome on its history row. Plain values (strings, UUIDs, an enum) so a broker can
 * serialize it as JSON; the `kind` property tells the variants apart when it is read back.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes(
    JsonSubTypes.Type(value = PushJob.ToTarget::class, name = "target"),
    JsonSubTypes.Type(value = PushJob.Multicast::class, name = "multicast"),
    JsonSubTypes.Type(value = PushJob.ToTopic::class, name = "topic")
)
sealed interface PushJob {
    /** The `notification_history` row the dispatcher marks SENT or FAILED. */
    val historyId: UUID
    val title: String
    val body: String
    val data: Map<String, String>

    data class ToTarget(
        override val historyId: UUID,
        val target: PushTarget,
        override val title: String,
        override val body: String,
        override val data: Map<String, String> = emptyMap()
    ) : PushJob

    data class Multicast(
        override val historyId: UUID,
        val targets: List<PushTarget>,
        override val title: String,
        override val body: String,
        override val data: Map<String, String> = emptyMap()
    ) : PushJob

    data class ToTopic(
        override val historyId: UUID,
        val topic: String,
        override val title: String,
        override val body: String,
        override val data: Map<String, String> = emptyMap()
    ) : PushJob
}
