package kz.innlab.starter.shared.event

import org.springframework.context.ApplicationEventPublisher

/**
 * Default [DomainEventPublisher]: in-process delivery through Spring's application events.
 *
 * Events arrive after commit, so listeners use a plain `@EventListener`; a
 * `@TransactionalEventListener` would never fire, because no transaction is active any more.
 * Listeners run on the thread that committed; one that does slow work should be `@Async`.
 */
class ApplicationEventDomainEventPublisher(
    private val applicationEventPublisher: ApplicationEventPublisher
) : DomainEventPublisher {

    override fun publish(event: DomainEvent) {
        applicationEventPublisher.publishEvent(event)
    }
}
