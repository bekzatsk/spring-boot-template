package kz.innlab.starter

import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.service.EmailMessage
import kz.innlab.starter.notification.service.MailboxReader
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.user.model.Role
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import java.util.UUID

/**
 * A consumer's own [MailboxReader] may return an outside sender's HTML as it came: the inbox
 * endpoint must clean it anyway, not rely on the reader having done so.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CustomMailboxReaderSanitizingIntegrationTest {

    @MockitoBean
    private lateinit var pushService: PushService

    @MockitoBean
    private lateinit var mailboxReader: MailboxReader

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var tokenService: TokenService

    @Test
    fun `HTML from a custom reader is sanitized before it reaches the admin`() {
        `when`(mailboxReader.getMessage(1)).thenReturn(
            EmailMessage(
                messageNumber = 1,
                subject = "Hi",
                from = "outside@example.com",
                to = listOf("inbox@example.com"),
                date = null,
                textBody = null,
                htmlBody = """<p>Hello</p><script>alert(1)</script><img src="https://tracker.example/p.gif">""",
                attachments = emptyList(),
                isRead = false
            )
        )
        val token = tokenService.generateAccessToken(UUID.randomUUID(), setOf(Role.USER, Role.ADMIN))

        mockMvc.perform(get("/api/v1/mail/inbox/1").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.htmlBody", containsString("<p>Hello</p>")))
            .andExpect(jsonPath("$.htmlBody", not(containsString("script"))))
            .andExpect(jsonPath("$.htmlBody", not(containsString("img"))))
    }
}
