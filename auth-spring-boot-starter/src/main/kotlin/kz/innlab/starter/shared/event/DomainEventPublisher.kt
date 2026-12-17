package kz.innlab.starter.shared.event

/**
 * Port that carries [DomainEvent]s out of the starter. The transport is the application's choice.
 *
 * The default, [ApplicationEventDomainEventPublisher], hands every event to Spring's
 * `ApplicationEventPublisher`, so an `@EventListener` in the application receives it in-process
 * with no broker. To send events to Kafka, RabbitMQ, Redis Streams or anything else, declare a bean
 * of this type; the default then steps aside:
 *
 * ```kotlin
 * @Bean
 * fun domainEventPublisher(kafka: KafkaTemplate<String, DomainEvent>) =
 *     DomainEventPublisher { kafka.send("auth-events", it.eventId.toString(), it) }
 * ```
 *
 * The starter calls [publish] only after the transaction that produced the event has committed
 * (through [DomainEvents]), so an implementation never sees an event for rolled-back state and
 * never runs its I/O inside a database transaction. An exception thrown here is logged and
 * swallowed: the change is already committed and the HTTP response must not turn into a 500.
 * Delivery is therefore at-most-once. An application that cannot lose an event needs a
 * transactional outbox: write the event to a table in the same transaction and relay it to the
 * broker from there.
 */
fun interface DomainEventPublisher {
    fun publish(event: DomainEvent)
}
