package kz.innlab.starter

import jakarta.mail.internet.MimeMessage
import jakarta.mail.Message
import com.icegreen.greenmail.util.GreenMail
import kz.innlab.starter.notification.service.EmailAttachment
import kz.innlab.starter.notification.service.MailService
import com.icegreen.greenmail.util.GreenMailUtil
import com.icegreen.greenmail.util.ServerSetupTest
import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.repository.MailHistoryRepository
import kz.innlab.starter.notification.repository.NotificationPreferenceRepository
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration

@SpringBootTest
@AutoConfigureMockMvc
class MailIntegrationTest {

    companion object {
        private val greenMail = GreenMail(ServerSetupTest.SMTP_IMAP)

        @JvmStatic
        @BeforeAll
        fun startMailServer() {
            greenMail.start()
        }

        @JvmStatic
        @AfterAll
        fun stopMailServer() {
            greenMail.stop()
        }

        @JvmStatic
        @DynamicPropertySource
        fun configureMailProperties(registry: DynamicPropertyRegistry) {
            registry.add("app.mail.enabled") { "true" }
            registry.add("app.mail.smtp.host") { "localhost" }
            registry.add("app.mail.smtp.port") { greenMail.smtp.port }
            registry.add("app.mail.smtp.username") { "" }
            registry.add("app.mail.smtp.password") { "" }
            registry.add("app.mail.smtp.from") { "test@example.com" }
            registry.add("app.mail.smtp.ssl-enabled") { "false" }
            registry.add("app.mail.imap.host") { "localhost" }
            registry.add("app.mail.imap.port") { greenMail.imap.port }
            registry.add("app.mail.imap.username") { "inbox@example.com" }
            registry.add("app.mail.imap.password") { "password" }
            registry.add("app.mail.imap.ssl-enabled") { "false" }
            registry.add("app.mail.retry.max-attempts") { "1" }
            registry.add("app.mail.retry.delay-ms") { "100" }
        }
    }

    @MockitoBean
    private lateinit var pushService: PushService

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var mailService: MailService

    @Autowired
    private lateinit var userRepository: UserRepository

    @Autowired
    private lateinit var refreshTokenRepository: RefreshTokenRepository

    @Autowired
    private lateinit var mailHistoryRepository: MailHistoryRepository

    @Autowired
    private lateinit var notificationPreferenceRepository: NotificationPreferenceRepository

    @Autowired
    private lateinit var tokenService: TokenService

    private lateinit var accessToken: String
    private lateinit var adminToken: String
    private lateinit var testUser: User

    @BeforeEach
    fun setUp() {
        // Bulk delete: an async send from the previous test may still be updating its row, and
        // deleteAll() would fail the version check on it.
        mailHistoryRepository.deleteAllInBatch()
        notificationPreferenceRepository.deleteAll()
        refreshTokenRepository.deleteAll()
        userRepository.deleteAll()

        testUser = userRepository.save(
            User(email = "sender@example.com").also {
                it.providers.add(AuthProvider.LOCAL)
            }
        )
        accessToken = tokenService.generateAccessToken(testUser.id, setOf(Role.USER))
        adminToken = tokenService.generateAccessToken(testUser.id, setOf(Role.USER, Role.ADMIN))

        greenMail.reset()
        greenMail.setUser("inbox@example.com", "inbox@example.com", "password")
        greenMail.setUser("test@example.com", "test@example.com", "password")
    }

    private fun authHeader() = "Bearer $accessToken"

    // --- Send email ---

    @Test
    fun `sendEmail returns 202 with mailId`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "recipient@example.com", "subject": "Test Subject", "textBody": "Hello"}""")
        )
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.mailId").exists())
    }

    @Test
    fun `sendEmail returns 403 for regular user`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "recipient@example.com", "subject": "Phish", "htmlBody": "<a href=x>x</a>"}""")
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `sendEmail with attachments returns 403 for regular user`() {
        mockMvc.perform(
            multipart("/api/v1/mail/send/with-attachments")
                .file(MockMultipartFile(
                    "email", "", MediaType.APPLICATION_JSON_VALUE,
                    """{"to": "recipient@example.com", "subject": "S", "textBody": "B"}""".toByteArray()
                ))
                .file(MockMultipartFile("files", "a.txt", "text/plain", ByteArray(8)))
                .header("Authorization", authHeader())
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `sendEmail rejects a recipient list`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "a@example.com, b@example.com", "subject": "S", "textBody": "B"}""")
        )
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `sendEmail delivers to SMTP server`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "recipient@example.com", "subject": "Delivery Test", "textBody": "Hello from test"}""")
        )
            .andExpect(status().isAccepted)

        await().atMost(Duration.ofSeconds(5)).until { greenMail.receivedMessages.isNotEmpty() }

        val messages = greenMail.receivedMessages
        assert(messages.isNotEmpty()) { "Expected at least one received message" }
        assert(messages[0].subject == "Delivery Test")
    }

    @Test
    fun `sendEmail with HTML body`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "recipient@example.com", "subject": "HTML Test", "htmlBody": "<h1>Hello</h1>"}""")
        )
            .andExpect(status().isAccepted)

        await().atMost(Duration.ofSeconds(5)).until { greenMail.receivedMessages.isNotEmpty() }

        val messages = greenMail.receivedMessages
        assert(messages.isNotEmpty()) { "Expected at least one received message" }
        assert(messages[0].subject == "HTML Test")
    }

    /** MailService.send used to drop htmlBody and attachments over SMTP and send the text alone. */
    @Test
    fun `direct send over SMTP keeps the HTML part and the attachments`() {
        mailService.send(
            to = "recipient@example.com",
            subject = "Direct",
            textBody = "plain",
            htmlBody = "<b>rich</b>",
            attachments = listOf(EmailAttachment("report.txt", "text/plain", "data".toByteArray()))
        )

        assert(greenMail.receivedMessages.size == 1)
        val raw = GreenMailUtil.getWholeMessage(greenMail.receivedMessages[0])
        assert("<b>rich</b>" in raw) { "HTML part missing" }
        assert("report.txt" in raw) { "attachment missing" }
    }

    @Test
    fun `mailHistory tracks sent email`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "recipient@example.com", "subject": "History Test", "textBody": "Track this"}""")
        )
            .andExpect(status().isAccepted)

        await().atMost(Duration.ofSeconds(5)).until { greenMail.receivedMessages.isNotEmpty() }

        mockMvc.perform(
            get("/api/v1/mail/history")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].subject").value("History Test"))
            .andExpect(jsonPath("$[0].toAddress").value("recipient@example.com"))
    }

    // --- IMAP inbox ---

    @Test
    fun `listInbox returns messages for admin`() {
        GreenMailUtil.sendTextEmailTest("inbox@example.com", "sender@test.com", "Inbox Test", "Message body")

        mockMvc.perform(
            get("/api/v1/mail/inbox")
                .header("Authorization", "Bearer $adminToken")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.messages[0].subject").value("Inbox Test"))
    }

    @Test
    fun `listInbox returns 403 for regular user`() {
        mockMvc.perform(
            get("/api/v1/mail/inbox")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `getMessage returns full email for admin`() {
        GreenMailUtil.sendTextEmailTest("inbox@example.com", "sender@test.com", "Full Email", "Body content")

        mockMvc.perform(
            get("/api/v1/mail/inbox/1")
                .header("Authorization", "Bearer $adminToken")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.subject").value("Full Email"))
            .andExpect(jsonPath("$.textBody").value("Body content"))
    }

    // --- Authentication ---

    @Test
    fun `unauthenticated request to mail returns 401`() {
        mockMvc.perform(get("/api/v1/mail/inbox"))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `unauthenticated request to send returns 401`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "a@b.com", "subject": "X", "textBody": "Y"}""")
        )
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `inbox HTML is sanitized before it reaches the admin`() {
        val session = greenMail.smtp.createSession()
        val message = MimeMessage(session).apply {
            setFrom("outsider@test.com")
            setRecipients(Message.RecipientType.TO, "inbox@example.com")
            subject = "Hostile"
            setContent("""<p onclick="steal()">Hi</p><script>steal()</script><a href="javascript:steal()">x</a><img src="https://tracker.example/p.gif">""", "text/html")
        }
        GreenMailUtil.sendMimeMessage(message)

        val body = mockMvc.perform(
            get("/api/v1/mail/inbox/1").header("Authorization", "Bearer $adminToken")
        ).andExpect(status().isOk).andReturn().response.contentAsString

        assert("Hi" in body)
        assert("<script" !in body && "onclick" !in body && "javascript:" !in body) { body }
        assert("tracker.example" !in body) { "remote images are tracking pixels: $body" }
    }

    @Test
    fun `listInbox rejects a negative offset`() {
        mockMvc.perform(
            get("/api/v1/mail/inbox").param("offset", "-5").header("Authorization", "Bearer $adminToken")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `subject longer than the history column is rejected`() {
        mockMvc.perform(
            post("/api/v1/mail/send")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"to": "recipient@example.com", "subject": "${"s".repeat(256)}", "textBody": "B"}""")
        ).andExpect(status().isBadRequest)
    }
}
