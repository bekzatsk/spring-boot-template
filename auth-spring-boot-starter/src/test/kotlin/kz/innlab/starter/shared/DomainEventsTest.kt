package kz.innlab.starter.shared

import kz.innlab.starter.shared.event.DomainEvent
import kz.innlab.starter.shared.event.DomainEventPublisher
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import java.time.Instant
import java.util.UUID

class DomainEventsTest {

    private data class TestEvent(
        override val eventId: UUID = UUID.randomUUID(),
        override val occurredAt: Instant = Instant.now(),
        override val type: String = "test.happened"
    ) : DomainEvent

    private val published = mutableListOf<DomainEvent>()
    private val events = DomainEvents({ published += it }, AfterCommitRunner())

    @AfterEach
    fun clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    @Test
    fun `outside a transaction the event is published at once`() {
        val event = TestEvent()
        events.raise(event)
        assertThat(published).containsExactly(event)
    }

    @Test
    fun `inside a transaction the event waits for the commit`() {
        TransactionSynchronizationManager.initSynchronization()
        val event = TestEvent()

        events.raise(event)
        assertThat(published).isEmpty()

        TransactionSynchronizationUtils.triggerAfterCommit()
        assertThat(published).containsExactly(event)
    }

    @Test
    fun `a rolled back transaction publishes nothing`() {
        TransactionSynchronizationManager.initSynchronization()
        events.raise(TestEvent())

        TransactionSynchronizationManager.clearSynchronization()
        assertThat(published).isEmpty()
    }

    @Test
    fun `a failing broker does not fail the caller`() {
        val failing = DomainEvents(DomainEventPublisher { error("broker down") }, AfterCommitRunner())
        assertThatCode { failing.raise(TestEvent()) }.doesNotThrowAnyException()
    }
}
