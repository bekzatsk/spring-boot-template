package kz.innlab.starter

import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.repository.VerificationCodeRepository
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.anyString
import org.mockito.Mockito.doThrow
import org.mockito.ArgumentMatchers.matches
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * The [EmailService] contract allows an implementation to throw. A provider outage must not turn
 * any code-sending flow into a 500: the code is stored, the user can ask for another one, and the
 * public flows must answer exactly as they do when the send succeeds.
 */
@SpringBootTest(properties = ["app.auth.email-verification.enabled=true"])
@AutoConfigureMockMvc
class CodeDeliveryFailureIntegrationTest {

    @MockitoBean private lateinit var emailService: EmailService
    @MockitoBean private lateinit var smsService: SmsService
    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var userRepository: UserRepository
    @Autowired private lateinit var refreshTokenRepository: RefreshTokenRepository
    @Autowired private lateinit var verificationCodeRepository: VerificationCodeRepository
    @Autowired private lateinit var passwordEncoder: PasswordEncoder
    @Autowired private lateinit var tokenService: TokenService
    @Autowired private lateinit var rateLimiter: RateLimiter

    @BeforeEach
    fun setUp() {
        refreshTokenRepository.deleteAll()
        verificationCodeRepository.deleteAll()
        userRepository.deleteAll()
        listOf("FORGOT_PASSWORD", "VERIFY_EMAIL").forEach { rateLimiter.reset("code-request:$it:$EMAIL") }
        // A plain RuntimeException, not one the exception handler maps to a 4xx (IllegalStateException
        // would answer 409): what an arbitrary provider client throws.
        doThrow(RuntimeException("SMTP down")).`when`(emailService).sendCode(anyString(), anyString(), anyString())
        doThrow(RuntimeException("SMS gateway down")).`when`(smsService).sendCode(anyString(), anyString())
    }

    private fun localUser(emailVerified: Boolean = true): User =
        userRepository.save(User(email = EMAIL).also {
            it.linkProvider(AuthProvider.LOCAL)
            it.passwordHash = passwordEncoder.encode(PASSWORD)
            it.emailVerified = emailVerified
        })

    private fun postJson(path: String, body: String, user: User? = null): ResultActions =
        mockMvc.perform(
            post(path).contentType(MediaType.APPLICATION_JSON).content(body).also { request ->
                if (user != null) {
                    request.header("Authorization", "Bearer ${tokenService.generateAccessToken(user.id, user.roles)}")
                }
            }
        )

    // matches() rather than eq(): eq() hands Kotlin's non-null parameter a null.
    private fun emailSendAttempted(purpose: String, to: String = EMAIL) =
        verify(emailService, timeout(5000)).sendCode(matches(Regex.escape(to)), anyString(), matches(purpose))

    @Test
    fun `registration succeeds when the verification email fails`() {
        postJson("/api/v1/auth/local/register", """{"email": "$EMAIL", "password": "$PASSWORD"}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.verificationId").exists())
        emailSendAttempted("VERIFY_EMAIL")
        // The registration committed: the failure came after it and did not roll it back.
        assert(userRepository.findByEmail(EMAIL) != null)
    }

    @Test
    fun `password reset answers 202 when the reset email fails`() {
        localUser()
        postJson("/api/v1/auth/forgot-password", """{"email": "$EMAIL"}""")
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.verificationId").exists())
        emailSendAttempted("FORGOT_PASSWORD")
    }

    @Test
    fun `verification resend answers 202 when the email fails`() {
        localUser(emailVerified = false)
        postJson("/api/v1/auth/verify-email/resend", """{"email": "$EMAIL"}""")
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.verificationId").exists())
        emailSendAttempted("VERIFY_EMAIL")
    }

    @Test
    fun `email OTP request succeeds when the code email fails`() {
        postJson("/api/v1/auth/email/request", """{"email": "$EMAIL"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.verificationId").exists())
        emailSendAttempted("EMAIL_LOGIN")
    }

    @Test
    fun `email change request succeeds when the email to the new address fails`() {
        val user = localUser()
        postJson(
            "/api/v1/users/me/change-email/request",
            """{"currentPassword": "$PASSWORD", "newEmail": "new@example.com"}""",
            user
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.verificationId").exists())
        emailSendAttempted("CHANGE_EMAIL", to = "new@example.com")
    }

    @Test
    fun `reauth code request succeeds when the email fails`() {
        val user = localUser()
        postJson("/api/v1/users/me/reauth/request", "", user)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.verificationId").exists())
            .andExpect(jsonPath("$.channel").value("EMAIL"))
        emailSendAttempted("REAUTH")
    }

    @Test
    fun `phone OTP request and phone change succeed when every SMS channel fails`() {
        postJson("/api/v1/auth/phone/request", """{"phone": "+77011234567"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.verificationId").exists())

        val user = localUser()
        postJson(
            "/api/v1/users/me/change-phone/request",
            """{"currentPassword": "$PASSWORD", "phone": "+77017654321"}""",
            user
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.verificationId").exists())
        verify(smsService, timeout(5000).times(2)).sendCode(anyString(), anyString())
    }

    private companion object {
        const val EMAIL = "outage@example.com"
        const val PASSWORD = "SecurePass123"
    }
}
