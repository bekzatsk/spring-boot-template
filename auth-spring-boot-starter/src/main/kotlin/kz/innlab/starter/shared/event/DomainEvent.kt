package kz.innlab.starter.shared.event

import java.time.Instant
import java.util.UUID

/**
 * Something that happened in the domain and that other parts of the system may react to:
 * a welcome email, an analytics record, a search index update, a message to another service.
 *
 * An interface, not a sealed class: a consumer application raises its own events through the same
 * [DomainEventPublisher]. Events carry ids, never personal data (email, phone): they may leave the
 * process through a message broker and live in its log for days. A listener that needs the email
 * loads the user.
 */
interface DomainEvent {
    /** Unique per event: lets a broker consumer drop a redelivered duplicate. */
    val eventId: UUID

    val occurredAt: Instant

    /** A stable name for routing and serialization, such as `user.registered`. */
    val type: String
}
