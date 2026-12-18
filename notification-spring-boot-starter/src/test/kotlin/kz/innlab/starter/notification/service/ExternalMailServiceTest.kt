package kz.innlab.starter.notification.service

import com.sun.net.httpserver.HttpServer
import kz.innlab.starter.config.MailProperties
import kz.innlab.starter.notification.model.MailHistory
import kz.innlab.starter.notification.model.MailStatus
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.net.InetSocketAddress
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class ExternalMailServiceTest {

    private val requests = CopyOnWriteArrayList<String>()
    private var answerDelay: Duration = Duration.ZERO

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/send") { exchange ->
            requests += exchange.requestBody.readAllBytes().decodeToString()
            Thread.sleep(answerDelay.toMillis())
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        // One thread per exchange: a request still sleeping must not hide the next one.
        executor = java.util.concurrent.Executors.newCachedThreadPool()
        start()
    }

    // Rows by id, as a database would hold them: the dispatcher re-reads the row it reports on.
    private val rows = java.util.concurrent.ConcurrentHashMap<UUID, MailHistory>()

    private val historyRepository = mock(MailHistoryRepository::class.java).also {
        `when`(it.save(any(MailHistory::class.java))).thenAnswer { invocation ->
            (invocation.arguments[0] as MailHistory).also { row -> rows[row.id] = row }
        }
        `when`(it.findById(any(UUID::class.java))).thenAnswer { invocation ->
            java.util.Optional.ofNullable(rows[invocation.arguments[0] as UUID])
        }
    }

    private fun service(readTimeout: Duration = Duration.ofSeconds(5), maxAttempts: Int = 3): ExternalMailService {
        val properties = MailProperties(
            retry = MailProperties.RetryProperties(maxAttempts = maxAttempts, delayMs = 10),
            external = MailProperties.ExternalProperties(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                masterKey = "key",
                readTimeout = readTimeout
            )
        )
        val transport = ExternalMailTransport(properties)
        val dispatcher = MailDispatcher(transport, historyRepository, properties)
        // Synchronous stand-in for the async default: the test reads the outcome right after.
        return ExternalMailService(
            transport, historyRepository, AfterCommitRunner(), MailJobPublisher(dispatcher::dispatch),
            MailSendPolicy(historyRepository, properties)
        )
    }

    @AfterEach
    fun stopServer() = server.stop(0)

    @Test
    fun `code email carries readable copy and the code`() {
        service().sendCode("user@example.com", "123456", "EMAIL_LOGIN")

        val body = requests.single()
        assertTrue(body.contains("123456"), body)
        assertTrue(body.contains("Your sign-in code"), body)
        assertTrue(body.contains("\"isHtml\":true"), body)
        assertFalse(body.contains("EMAIL_LOGIN"), body)
    }

    @Test
    fun `a late answer is an unknown outcome, not a failure`() {
        answerDelay = Duration.ofMillis(1500)
        val service = service(readTimeout = Duration.ofMillis(300))

        assertThrows<MailOutcomeUnknownException> {
            service.send("user@example.com", "Subject", "text", null)
        }

        requests.clear()
        val id = service.sendEmail(UUID.randomUUID(), "user@example.com", "Subject", "text", null)
        assertEquals(MailStatus.PENDING, rows.getValue(id).status)
        // Retrying could deliver it twice: one request, one attempt.
        assertEquals(1, requests.size)
        assertEquals(1, rows.getValue(id).attempts)
    }

    @Test
    fun `an unreachable service is a failure`() {
        val service = service()
        server.stop(0)

        val id = service.sendEmail(UUID.randomUUID(), "user@example.com", "Subject", "text", null)
        assertEquals(MailStatus.FAILED, rows.getValue(id).status)
        assertEquals(3, rows.getValue(id).attempts)
    }

    @Test
    fun `a tracked email inside a transaction reaches the service only after commit`() {
        TransactionSynchronizationManager.initSynchronization()
        try {
            service().sendEmail(UUID.randomUUID(), "user@example.com", "Subject", "text", null)
            assertTrue(requests.isEmpty(), "HTTP call made before commit: $requests")

            TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCommit() }
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }
        assertEquals(1, requests.size)
    }

    @Test
    fun `a tracked email outside a transaction is sent and recorded as sent`() {
        val id = service().sendEmail(UUID.randomUUID(), "user@example.com", "Subject", "text", null)

        assertEquals(1, requests.size)
        assertEquals(MailStatus.SENT, rows.getValue(id).status)
    }

    @Test
    fun `attachments are refused loudly, not dropped`() {
        val attachment = EmailAttachment("report.txt", "text/plain", "data".toByteArray())
        val service = service()

        val direct = assertThrows<UnsupportedOperationException> {
            service.send("user@example.com", "Subject", "text", null, listOf(attachment))
        }
        assertTrue(direct.message!!.contains("attachments"), direct.message)
        assertThrows<UnsupportedOperationException> {
            service.sendEmail(UUID.randomUUID(), "user@example.com", "Subject", "text", null, listOf(attachment))
        }
        assertTrue(requests.isEmpty(), "request sent without its attachments: $requests")
        org.mockito.Mockito.verify(historyRepository, org.mockito.Mockito.never()).save(any(MailHistory::class.java))
    }
}
