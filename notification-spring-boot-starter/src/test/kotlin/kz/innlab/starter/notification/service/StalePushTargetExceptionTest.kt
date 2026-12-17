package kz.innlab.starter.notification.service

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class StalePushTargetExceptionTest {

    @Test
    fun `the message carries nothing from the cause`() {
        val cause = IllegalStateException("token dead-token rejected, Authorization: Bearer provider-secret")

        val exception = StalePushTargetException("dead-token", cause)

        assertFalse(exception.message.orEmpty().contains("provider-secret"), exception.message)
        assertFalse(exception.message.orEmpty().contains("dead-token"), exception.message)
        assertSame(cause, exception.cause)
    }
}
