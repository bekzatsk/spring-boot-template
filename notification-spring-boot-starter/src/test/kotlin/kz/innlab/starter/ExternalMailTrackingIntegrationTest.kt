package kz.innlab.starter

import com.sun.net.httpserver.HttpServer
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.model.MailStatus
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.notification.service.ExternalMailService
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.user.model.Role
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.net.InetSocketAddress
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Tracked mail over the external HTTP service in a real context: a real database (H2), real
 * transactions, the default async [kz.innlab.starter.notification.service.MailJobPublisher].
 */
@SpringBootTest
@AutoConfigureMockMvc
class ExternalMailTrackingIntegrationTest {

    companion object {
        private val requests = CopyOnWriteArrayList<String>()

        /** Statuses answered in order; 200 once the queue is empty. */
        private val answers = ConcurrentLinkedQueue<Int>()

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/send") { exchange ->
                requests += exchange.requestBody.readAllBytes().decodeToString()
                exchange.sendResponseHeaders(answers.poll() ?: 200, -1)
                exchange.close()
            }
            executor = Executors.newCachedThreadPool()
            start()
        }

        @JvmStatic
        @AfterAll
        fun stopServer() = server.stop(0)

        @JvmStatic
        @DynamicPropertySource
        fun externalMail(registry: DynamicPropertyRegistry) {
            registry.add("app.mail.enabled") { "false" }
            registry.add("app.mail.external.base-url") { "http://127.0.0.1:${server.address.port}" }
            registry.add("app.mail.external.master-key") { "test-key" }
            registry.add("app.mail.retry.max-attempts") { "3" }
            registry.add("app.mail.retry.delay-ms") { "20" }
        }
    }

    @MockitoBean
    private lateinit var pushService: PushService

    @Autowired
    private lateinit var mailService: MailService

    @Autowired
    private lateinit var mailHistoryRepository: MailHistoryRepository

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var tokenService: TokenService

    @BeforeEach
    fun reset() {
        requests.clear()
        answers.clear()
        mailHistoryRepository.deleteAllInBatch()
    }

    private fun send(subject: String) =
        mailService.sendEmail(UUID.randomUUID(), "user@example.com", subject, "text")

    @Test
    fun `the external service is the tracked mail service`() {
        assertTrue(mailService is ExternalMailService, mailService.javaClass.name)
    }

    @Test
    fun `a failure followed by a successful retry is stored as sent with the attempts made`() {
        answers += 500

        val id = send("Retry then success")

        await().atMost(Duration.ofSeconds(5)).until {
            mailHistoryRepository.findById(id).map { it.status == MailStatus.SENT }.orElse(false)
        }
        val row = mailHistoryRepository.findById(id).orElseThrow()
        assertEquals(MailStatus.SENT, row.status)
        assertEquals(2, row.attempts)
        assertEquals(2, requests.size)
    }

    @Test
    fun `exhausted retries are stored as failed with the attempts made`() {
        answers += listOf(500, 500, 500)

        val id = send("Always failing")

        await().atMost(Duration.ofSeconds(5)).until {
            mailHistoryRepository.findById(id).map { it.status == MailStatus.FAILED }.orElse(false)
        }
        val row = mailHistoryRepository.findById(id).orElseThrow()
        assertEquals(MailStatus.FAILED, row.status)
        assertEquals(3, row.attempts)
        assertEquals(3, requests.size)
    }

    @Test
    fun `inside a transaction the HTTP call waits for commit and never happens on rollback`() {
        val transaction = TransactionTemplate(transactionManager)

        val id = transaction.execute {
            val id = send("Committed")
            // Give a wrongly synchronous or eager send time to show up.
            Thread.sleep(300)
            assertTrue(requests.isEmpty(), "HTTP call made before commit: $requests")
            id
        }!!
        await().atMost(Duration.ofSeconds(5)).until { requests.size == 1 }
        await().atMost(Duration.ofSeconds(5)).until {
            mailHistoryRepository.findById(id).map { it.status == MailStatus.SENT }.orElse(false)
        }

        requests.clear()
        transaction.execute { status ->
            send("Rolled back")
            status.setRollbackOnly()
        }
        Thread.sleep(500)
        assertTrue(requests.isEmpty(), "HTTP call made for a rolled-back transaction: $requests")
    }

    @Test
    fun `attachments over the external service are refused with 400 before anything is saved or sent`() {
        // The external service takes no attachments: the API answers 400, not 500, and the refused
        // request neither stores a history row (so it costs no quota) nor reaches the service.
        val token = tokenService.generateAccessToken(UUID.randomUUID(), setOf(Role.USER, Role.ADMIN))
        val email = MockMultipartFile(
            "email", "", MediaType.APPLICATION_JSON_VALUE,
            """{"to": "recipient@example.com", "subject": "S", "textBody": "B"}""".toByteArray()
        )
        val file = MockMultipartFile("files", "a.txt", "text/plain", "hello".toByteArray())

        mockMvc.perform(
            multipart("/api/v1/mail/send/with-attachments")
                .file(email)
                .file(file)
                .header("Authorization", "Bearer $token")
        )
            .andExpect(status().isBadRequest)

        Thread.sleep(200)
        assertEquals(0, mailHistoryRepository.count())
        assertTrue(requests.isEmpty(), "HTTP call made for a refused email: $requests")
    }
}
