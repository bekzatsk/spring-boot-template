package kz.innlab.starter

import kz.innlab.starter.authentication.model.TelegramSessionStatus
import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.repository.TelegramAuthSessionRepository
import kz.innlab.starter.authentication.repository.VerificationCodeRepository
import kz.innlab.starter.authentication.service.AuthTokenIssuer
import kz.innlab.starter.authentication.service.TelegramBotMessages
import kz.innlab.starter.authentication.service.TelegramBotService
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.user.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import kz.innlab.starter.user.model.User
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.never
import org.mockito.Mockito.reset
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

/**
 * Telegram login codes go through VerificationCodeService, so they share the limits of every
 * other channel: the cross-code guessing budget, the send limits, and attempts that are recorded
 * independently of the caller's transaction.
 */
@SpringBootTest(
    properties = [
        "app.auth.rate-limit.otp-verify.max-attempts=4",
        "app.auth.rate-limit.otp-verify.window-seconds=3600",
        "app.auth.rate-limit.code-send-per-client.max-attempts=2"
    ]
)
@AutoConfigureMockMvc
class TelegramCodeLimitsIntegrationTest {

    @MockitoBean private lateinit var telegramBotService: TelegramBotService
    @MockitoSpyBean private lateinit var authTokenIssuer: AuthTokenIssuer

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var userRepository: UserRepository
    @Autowired private lateinit var refreshTokenRepository: RefreshTokenRepository
    @Autowired private lateinit var sessionRepository: TelegramAuthSessionRepository
    @Autowired private lateinit var verificationCodeRepository: VerificationCodeRepository
    @Autowired private lateinit var rateLimiter: RateLimiter
    @Autowired private lateinit var messages: TelegramBotMessages
    @Autowired private lateinit var jdbcTemplate: JdbcTemplate

    private val mapper = JsonMapper.builder().build()
    private val telegramUserId = 777000222L
    private val chatId = 777000222L
    private var lastCode: String? = null

    @BeforeEach
    fun setUp() {
        refreshTokenRepository.deleteAll()
        sessionRepository.deleteAll()
        verificationCodeRepository.deleteAll()
        userRepository.deleteAll()
        rateLimiter.reset("otp-verify:TELEGRAM_LOGIN:$telegramUserId")
        rateLimiter.reset("code-send:client:127.0.0.1")
        lastCode = null
        doAnswer { lastCode = Regex("\\d{6}").find(it.arguments[1] as String)?.value ?: lastCode; null }
            .`when`(telegramBotService).sendMessage(anyLong(), anyString())
    }

    // Mockito's any() is null; Kotlin would reject it for a non-null parameter at the call site.
    @Suppress("UNCHECKED_CAST")
    private fun anyUser(): User = any(User::class.java) ?: User(email = "")

    private fun code(): String = lastCode ?: error("no code was sent")

    private fun wrong(code: String) = if (code == "000000") "111111" else "000000"

    private fun initSession(): String {
        val body = mockMvc.perform(post("/api/v1/auth/telegram/init").contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isCreated)
            .andReturn().response.contentAsString
        return mapper.readTree(body).get("sessionId").asString()
    }

    private fun start(sessionId: String) {
        mockMvc.perform(
            post("/telegram/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Telegram-Bot-Api-Secret-Token", "test-secret")
                .content(
                    """
                    {
                        "update_id": 1,
                        "message": {
                            "message_id": 1,
                            "from": {"id": $telegramUserId, "is_bot": false, "first_name": "Aidana"},
                            "chat": {"id": $chatId, "type": "private"},
                            "date": 1700000000,
                            "text": "/start $sessionId"
                        }
                    }
                    """.trimIndent()
                )
        ).andExpect(status().isOk)
    }

    private fun verify(sessionId: String, code: String): ResultActions =
        mockMvc.perform(
            post("/api/v1/auth/telegram/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"sessionId": "$sessionId", "code": "$code"}""")
        )

    private fun resend(sessionId: String): ResultActions =
        mockMvc.perform(
            post("/api/v1/auth/telegram/resend")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"sessionId": "$sessionId"}""")
        )

    /**
     * Skips the resend cooldown the way a minute of waiting would: session and code side.
     * The previous code's row stays: its creation time is moved back, as a minute of waiting would.
     */
    private fun waitOutCooldown(sessionId: String) {
        val session = sessionRepository.findBySessionId(sessionId) ?: error("no session $sessionId")
        session.codeSentAt = Instant.now().minusSeconds(61)
        sessionRepository.save(session)
        waitOutCodeCooldown()
    }

    private fun waitOutCodeCooldown() {
        val rewound = jdbcTemplate.update(
            "UPDATE auth.verification_codes SET created_at = ? WHERE purpose = 'TELEGRAM_LOGIN'",
            java.sql.Timestamp.from(Instant.now().minusSeconds(61))
        )
        check(rewound == 1) { "expected the previous code's row, found $rewound" }
    }

    @Test
    fun `a resent code does not reset the guessing budget`() {
        val sessionId = initSession()
        start(sessionId)
        repeat(3) { verify(sessionId, wrong(code())) }

        waitOutCooldown(sessionId)
        resend(sessionId).andExpect(status().isOk)
        verify(sessionId, wrong(code()))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error").value("INVALID_CODE"))

        // Budget of 4 spent: even the right code is refused, with the endpoint's usual body.
        verify(sessionId, code())
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.verified").value(false))
            .andExpect(jsonPath("$.error").value("MAX_ATTEMPTS"))
    }

    @Test
    fun `resend counts against the per-client send limit`() {
        val sessionId = initSession()
        start(sessionId) // send 1 of 2
        waitOutCooldown(sessionId)
        resend(sessionId).andExpect(status().isOk) // send 2 of 2

        waitOutCooldown(sessionId)
        resend(sessionId)
            .andExpect(status().isTooManyRequests)
            .andExpect(header().exists("Retry-After"))
    }

    @Test
    fun `webhook start counts against the send limit of the address that opened the session`() {
        // Spend the per-client limit of 2 through the API: a bot start and a resend.
        val first = initSession()
        start(first)
        waitOutCooldown(first)
        resend(first).andExpect(status().isOk)
        waitOutCodeCooldown()
        lastCode = null

        val sessionId = initSession()
        start(sessionId)

        verify(telegramBotService).sendMessage(chatId, messages.tooManyRequests())
        assertNull(lastCode, "no code may be sent once the limit is spent")
        val session = sessionRepository.findBySessionId(sessionId)!!
        assertEquals(TelegramSessionStatus.PENDING, session.status)
    }

    @Test
    fun `a second session of the same Telegram user within a minute is told to wait`() {
        val first = initSession()
        start(first)
        val firstCode = code()

        val second = initSession()
        start(second)

        verify(telegramBotService).sendMessage(chatId, messages.tooManyRequests())
        assertEquals(TelegramSessionStatus.PENDING, sessionRepository.findBySessionId(second)!!.status)
        // The refusal took nothing from the first session.
        verify(first, firstCode).andExpect(status().isOk).andExpect(jsonPath("$.verified").value(true))
    }

    @Test
    fun `a used code stays used when the sign-in transaction rolls back`() {
        val sessionId = initSession()
        start(sessionId)
        val code = code()

        doThrow(IllegalStateException("token store down")).`when`(authTokenIssuer).issue(anyUser())
        verify(sessionId, code).andExpect(status().isConflict)
        reset(authTokenIssuer)

        // The rollback took the session back to CODE_SENT, but the code was burned on its own.
        verify(sessionId, code)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.verified").value(false))
        val codes = verificationCodeRepository.findAll()
        assertEquals(1, codes.size)
        assertEquals(true, codes[0].used)
        assertEquals(1, codes[0].attempts)
    }

    @Test
    fun `wrong attempts are recorded on the code`() {
        val sessionId = initSession()
        start(sessionId)
        verify(sessionId, wrong(code()))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.attemptsLeft").value(2))

        assertEquals(1, verificationCodeRepository.findAll().single().attempts)
        verify(telegramBotService, never()).sendMessage(chatId, messages.tooManyRequests())
    }
}
