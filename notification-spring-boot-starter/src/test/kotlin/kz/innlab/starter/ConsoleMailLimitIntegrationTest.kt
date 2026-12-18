package kz.innlab.starter

import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.service.ConsoleMailService
import kz.innlab.starter.notification.service.EmailAttachment
import kz.innlab.starter.notification.service.MailService
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * The attachment caps hold with the built-in console mail service too (mail off): the service
 * refuses an oversized attachment itself, and the mail API answers 400.
 */
@SpringBootTest(
    properties = [
        "app.mail.enabled=false",
        "app.mail.limits.max-attachment-bytes=64"
    ]
)
@AutoConfigureMockMvc
class ConsoleMailLimitIntegrationTest {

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
    private lateinit var tokenService: TokenService

    private lateinit var accessToken: String

    @BeforeEach
    fun setUp() {
        refreshTokenRepository.deleteAll()
        userRepository.deleteAll()
        val user = userRepository.save(
            User(email = "console-sender@example.com").also { it.providers.add(AuthProvider.LOCAL) }
        )
        accessToken = tokenService.generateAccessToken(user.id, setOf(Role.USER, Role.ADMIN))
    }

    @Test
    fun `the console mail service refuses an attachment over the cap`() {
        assertThat(mailService).isInstanceOf(ConsoleMailService::class.java)
        val oversized = EmailAttachment("big.txt", "text/plain", ByteArray(128) { 'a'.code.toByte() })

        assertThatThrownBy {
            mailService.sendEmail(
                userId = UUID.randomUUID(), to = "recipient@example.com", subject = "S", textBody = "B",
                attachments = listOf(oversized)
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `an attachment over the cap is answered with 400 under the console mail service`() {
        val email = MockMultipartFile(
            "email", "", MediaType.APPLICATION_JSON_VALUE,
            """{"to": "recipient@example.com", "subject": "S", "textBody": "B"}""".toByteArray()
        )
        val oversized = MockMultipartFile("files", "big.txt", "text/plain", ByteArray(128) { 'a'.code.toByte() })

        mockMvc.perform(
            multipart("/api/v1/mail/send/with-attachments")
                .file(email)
                .file(oversized)
                .header("Authorization", "Bearer $accessToken")
        ).andExpect(status().isBadRequest)
    }
}
