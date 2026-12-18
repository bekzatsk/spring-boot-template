package kz.innlab.starter

import java.time.Duration
import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.repository.VerificationCodeRepository
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.shared.password.PasswordPolicyViolationException
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.AdminUserService
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.anyString
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * Every place that sets a password goes through `PasswordPolicy`, whose default demands
 * `app.auth.password.min-length` (10) to `max-length` (128) characters. Nine characters are one too
 * few, ten are enough — at each of the five entry points, through HTTP and through the service.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PasswordPolicyIntegrationTest {

    companion object {
        const val NINE = "Abcdefg12"
        const val TEN = "Abcdefg123"
    }

    @MockitoBean private lateinit var emailService: EmailService

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var userRepository: UserRepository
    @Autowired private lateinit var refreshTokenRepository: RefreshTokenRepository
    @Autowired private lateinit var verificationCodeRepository: VerificationCodeRepository
    @Autowired private lateinit var passwordEncoder: PasswordEncoder
    @Autowired private lateinit var tokenService: TokenService
    @Autowired private lateinit var rateLimiter: RateLimiter
    @Autowired private lateinit var adminUserService: AdminUserService

    private lateinit var admin: User
    private lateinit var member: User

    @BeforeEach
    fun setUp() {
        SecurityContextHolder.clearContext()
        refreshTokenRepository.deleteAll()
        verificationCodeRepository.deleteAll()
        userRepository.deleteAll()
        rateLimiter.reset("code-request:FORGOT_PASSWORD:member@example.com")
        rateLimiter.reset("login:member@example.com")
        admin = userRepository.save(User(email = "admin@example.com").also {
            it.linkProvider(AuthProvider.LOCAL); it.roles.add(Role.ADMIN)
        })
        member = userRepository.save(User(email = "member@example.com").also {
            it.linkProvider(AuthProvider.LOCAL)
            it.passwordHash = passwordEncoder.encode("Current-Password-1")
        })
    }

    private fun adminToken() = tokenService.generateAccessToken(admin.id, setOf(Role.USER, Role.ADMIN))
    private fun memberToken() = tokenService.generateAccessToken(member.id, setOf(Role.USER))

    private fun ResultActions.rejectedByPolicy(): ResultActions = andExpect(status().isBadRequest)
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.error").value("Bad Request"))
        .andExpect(jsonPath("$.message", containsString("Password must be 10-128 characters")))

    private fun register(password: String) = mockMvc.perform(
        post("/api/v1/auth/local/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email": "new-${password.length}@example.com", "password": "$password"}""")
    )

    @Test
    fun `registration needs ten characters`() {
        register(NINE).rejectedByPolicy()
        assertThat(userRepository.findByEmailIgnoreCase("new-9@example.com")).isNull()
        register(TEN).andExpect(status().isCreated)
    }

    private fun changePassword(password: String) = mockMvc.perform(
        post("/api/v1/users/me/change-password")
            .header("Authorization", "Bearer ${memberToken()}")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"currentPassword": "Current-Password-1", "newPassword": "$password"}""")
    )

    @Test
    fun `change password needs ten characters`() {
        changePassword(NINE).rejectedByPolicy()
        assertThat(passwordEncoder.matches("Current-Password-1", userRepository.findById(member.id).get().passwordHash)).isTrue()
        changePassword(TEN).andExpect(status().isOk)
        assertThat(passwordEncoder.matches(TEN, userRepository.findById(member.id).get().passwordHash)).isTrue()
    }

    @Test
    fun `reset password needs ten characters and a refusal does not burn the code`() {
        var code: String? = null
        doAnswer { code = it.arguments[1] as String; null }
            .`when`(emailService).sendCode(anyString(), anyString(), anyString())
        val body = mockMvc.perform(
            post("/api/v1/auth/forgot-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email": "member@example.com"}""")
        ).andExpect(status().isAccepted).andReturn().response.contentAsString
        val verificationId = Regex("\"verificationId\"\\s*:\\s*\"([^\"]+)\"").find(body)!!.groupValues[1]
        await().atMost(Duration.ofSeconds(5)).until { code != null }

        fun reset(password: String) = mockMvc.perform(
            post("/api/v1/auth/reset-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"verificationId": "$verificationId", "email": "member@example.com", "code": "$code", "newPassword": "$password"}""")
        )
        reset(NINE).rejectedByPolicy()
        reset(TEN).andExpect(status().isOk)
        assertThat(passwordEncoder.matches(TEN, userRepository.findById(member.id).get().passwordHash)).isTrue()
    }

    private fun adminCreate(password: String) = mockMvc.perform(
        post("/api/v1/admin/users")
            .header("Authorization", "Bearer ${adminToken()}")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email": "created-${password.length}@example.com", "password": "$password"}""")
    )

    @Test
    fun `admin user creation needs ten characters`() {
        adminCreate(NINE).rejectedByPolicy()
        assertThat(userRepository.findByEmailIgnoreCase("created-9@example.com")).isNull()
        adminCreate(TEN).andExpect(status().isCreated)
    }

    private fun adminSetPassword(password: String) = mockMvc.perform(
        patch("/api/v1/admin/users/${member.id}/password")
            .header("Authorization", "Bearer ${adminToken()}")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"newPassword": "$password"}""")
    )

    @Test
    fun `admin password update needs ten characters`() {
        adminSetPassword(NINE).rejectedByPolicy()
        adminSetPassword(TEN).andExpect(status().isOk)
        assertThat(passwordEncoder.matches(TEN, userRepository.findById(member.id).get().passwordHash)).isTrue()
    }

    @Test
    fun `a consumer calling the admin service directly cannot set a short password`() {
        assertThatThrownBy { adminUserService.updatePassword(admin.id, member.id, NINE, false) }
            .isInstanceOf(PasswordPolicyViolationException::class.java)
            .hasMessageContaining("Password must be 10-128 characters")
        assertThat(passwordEncoder.matches("Current-Password-1", userRepository.findById(member.id).get().passwordHash)).isTrue()

        assertThatThrownBy { adminUserService.createUser(admin.id, "direct@example.com", NINE, null, null, false) }
            .isInstanceOf(PasswordPolicyViolationException::class.java)
        assertThat(userRepository.findByEmailIgnoreCase("direct@example.com")).isNull()
    }

    @Test
    fun `an over-long password is refused before hashing`() {
        register("a".repeat(129)).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message", containsString("Password must be 10-128 characters")))
    }

    @Test
    fun `an existing password shorter than the minimum still signs in`() {
        // Set before the minimum went up from 8 to 10: the policy guards setting a password, not login.
        member.passwordHash = passwordEncoder.encode("Eight-8c")
        userRepository.save(member)
        mockMvc.perform(
            post("/api/v1/auth/local/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"email": "member@example.com", "password": "Eight-8c"}""")
        ).andExpect(status().isOk).andExpect(jsonPath("$.accessToken").exists())
    }
}

/** `app.auth.password.min-length` moves the minimum the default policy enforces. */
@SpringBootTest(properties = ["app.auth.password.min-length=12"])
@AutoConfigureMockMvc
class PasswordMinLengthPropertyIntegrationTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var userRepository: UserRepository

    private fun register(password: String) = mockMvc.perform(
        post("/api/v1/auth/local/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email": "min12-${password.length}@example.com", "password": "$password"}""")
    )

    @Test
    fun `a raised minimum refuses eleven characters and accepts twelve`() {
        userRepository.findByEmailIgnoreCase("min12-12@example.com")?.let { userRepository.delete(it) }
        register("Abcdefgh123").andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message", containsString("Password must be 12-128 characters")))
        register("Abcdefgh1234").andExpect(status().isCreated)
    }
}
