package kz.innlab.starter.notification.service

import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.`when`

class FirebasePushServiceTest {

    private val service = FirebasePushService()

    private fun failingWith(errorCode: MessagingErrorCode, send: () -> Unit): Pair<Throwable, FirebaseMessagingException> {
        val failure = mock(FirebaseMessagingException::class.java)
        `when`(failure.messagingErrorCode).thenReturn(errorCode)
        val messaging = mock(FirebaseMessaging::class.java)
        `when`(messaging.send(any(Message::class.java))).thenThrow(failure)

        return mockStatic(FirebaseMessaging::class.java).use { statics ->
            statics.`when`<FirebaseMessaging> { FirebaseMessaging.getInstance() }.thenReturn(messaging)
            assertThrows(Throwable::class.java) { send() } to failure
        }
    }

    @Test
    fun `an unregistered token is reported as a stale target`() {
        val (thrown, failure) = failingWith(MessagingErrorCode.UNREGISTERED) {
            service.sendToToken("dead-token", "T", "B", emptyMap())
        }

        assertEquals("dead-token", (thrown as? StalePushTargetException)?.target)
        assertSame(failure, thrown.cause)
    }

    @Test
    fun `an invalid FID is reported as a stale target`() {
        val (thrown, _) = failingWith(MessagingErrorCode.INVALID_ARGUMENT) {
            service.sendToFid("dead-fid", "T", "B", emptyMap())
        }

        assertEquals("dead-fid", (thrown as? StalePushTargetException)?.target)
    }

    @Test
    fun `another Firebase error is not reported as a stale target`() {
        val (thrown, failure) = failingWith(MessagingErrorCode.UNAVAILABLE) {
            service.sendToToken("live-token", "T", "B", emptyMap())
        }

        assertSame(failure, thrown)
    }
}
