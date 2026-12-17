package kz.innlab.starter.shared.event

import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * The one way the starter raises a [DomainEvent]. It decides *when* an event leaves: after the
 * current transaction commits, or at once outside a transaction. [DomainEventPublisher] decides
 * *how*. Keeping the timing here means a consumer's Kafka or RabbitMQ publisher gets the
 * after-commit guarantee without writing it.
 */
@Component
class DomainEvents(
    private val publisher: DomainEventPublisher,
    private val afterCommitRunner: AfterCommitRunner
) {

    fun raise(event: DomainEvent) {
        afterCommitRunner.run {
            try {
                publisher.publish(event)
            } catch (e: Exception) {
                // The state change is committed; failing the request now would report an error for
                // work that succeeded. See DomainEventPublisher on at-most-once delivery.
                logger.error("Could not publish {} {}: {}", event.type, event.eventId, e.message, e)
            }
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(DomainEvents::class.java)
    }
}
