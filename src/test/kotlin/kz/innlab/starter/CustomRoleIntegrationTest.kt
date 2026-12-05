package kz.innlab.starter

import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.AdminAuditLogRepository
import kz.innlab.starter.user.repository.RoleDefinitionRepository
import kz.innlab.starter.user.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** Roles kept in the `roles` table and managed at runtime through `/api/v1/admin/roles`. */
@SpringBootTest
@AutoConfigureMockMvc
class CustomRoleIntegrationTest {

    @MockitoBean private lateinit var pushService: PushService
    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var userRepository: UserRepository
    @Autowired private lateinit var roleRepository: RoleDefinitionRepository
    @Autowired private lateinit var refreshTokenRepository: RefreshTokenRepository
    @Autowired private lateinit var auditLogRepository: AdminAuditLogRepository
    @Autowired private lateinit var tokenService: TokenService
    @Autowired private lateinit var jwtDecoder: JwtDecoder

    private lateinit var adminToken: String
    private lateinit var userToken: String
    private lateinit var member: User

    @BeforeEach
    fun setUp() {
        refreshTokenRepository.deleteAll()
        userRepository.deleteAll()
        roleRepository.deleteAll()
        val admin = userRepository.save(User(email = "admin@example.com").also {
            it.providers.add(AuthProvider.LOCAL)
            it.roles.add(Role.ADMIN)
        })
        member = userRepository.save(User(email = "member@example.com").also { it.providers.add(AuthProvider.LOCAL) })
        adminToken = tokenService.generateAccessToken(admin.id, setOf(Role.USER, Role.ADMIN))
        userToken = tokenService.generateAccessToken(member.id, setOf(Role.USER))
    }

    private fun asAdmin(request: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder) =
        mockMvc.perform(request.header("Authorization", "Bearer $adminToken").contentType(MediaType.APPLICATION_JSON))

    private fun createRole(name: String) =
        asAdmin(post("/api/v1/admin/roles").content("""{"name": "$name", "description": "test"}"""))

    private fun assignRoles(body: String) = asAdmin(patch("/api/v1/admin/users/${member.id}/roles").content(body))

    @Test
    fun `list shows the built-in roles first, with user counts`() {
        createRole("MANAGER").andExpect(status().isCreated)
        asAdmin(get("/api/v1/admin/roles"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].name").value("USER"))
            .andExpect(jsonPath("$[0].builtIn").value(true))
            .andExpect(jsonPath("$[0].userCount").value(2))
            .andExpect(jsonPath("$[1].name").value("ADMIN"))
            .andExpect(jsonPath("$[1].userCount").value(1))
            .andExpect(jsonPath("$[2].name").value("MANAGER"))
            .andExpect(jsonPath("$[2].builtIn").value(false))
            .andExpect(jsonPath("$[2].userCount").value(0))
    }

    @Test
    fun `role management is admin-only`() {
        mockMvc.perform(get("/api/v1/admin/roles").header("Authorization", "Bearer $userToken"))
            .andExpect(status().isForbidden)
        mockMvc.perform(
            post("/api/v1/admin/roles").header("Authorization", "Bearer $userToken")
                .contentType(MediaType.APPLICATION_JSON).content("""{"name": "HACKER"}""")
        ).andExpect(status().isForbidden)
    }

    @Test
    fun `a created role can be assigned, is reloaded and travels in the token`() {
        createRole("MANAGER").andExpect(status().isCreated).andExpect(jsonPath("$.name").value("MANAGER"))
        assignRoles("""{"roles": ["USER", "MANAGER"]}""").andExpect(status().isOk)

        val reloaded = userRepository.findById(member.id).orElseThrow()
        assertThat(reloaded.roles).containsExactlyInAnyOrder(Role.USER, Role.of("MANAGER"))
        val token = tokenService.generateAccessToken(reloaded.id, reloaded.roles)
        assertThat(jwtDecoder.decode(token).getClaimAsStringList("roles")).containsExactlyInAnyOrder("USER", "MANAGER")
        assertThat(auditLogRepository.findAll().map { it.action }).contains("CREATE_ROLE", "UPDATE_ROLES")
    }

    @Test
    fun `creating a role twice or a built-in one answers 409, a malformed name 400`() {
        createRole("MANAGER").andExpect(status().isCreated)
        createRole("MANAGER").andExpect(status().isConflict)
        createRole("ADMIN").andExpect(status().isConflict)
        createRole("manager").andExpect(status().isBadRequest)
    }

    @Test
    fun `a role that was never created cannot be assigned`() {
        assignRoles("""{"roles": ["USER", "AUDITOR"]}""").andExpect(status().isBadRequest)
        assertThat(userRepository.findById(member.id).orElseThrow().roles).containsExactly(Role.USER)
        asAdmin(
            post("/api/v1/admin/users")
                .content("""{"email": "new@example.com", "password": "SecurePass123", "roles": ["AUDITOR"]}""")
        ).andExpect(status().isBadRequest)
        assertThat(userRepository.findByEmail("new@example.com")).isNull()
    }

    @Test
    fun `built-in roles cannot be deleted`() {
        asAdmin(delete("/api/v1/admin/roles/USER")).andExpect(status().isConflict)
        asAdmin(delete("/api/v1/admin/roles/ADMIN")).andExpect(status().isConflict)
    }

    @Test
    fun `a role in use cannot be deleted until no user holds it`() {
        createRole("MANAGER").andExpect(status().isCreated)
        assignRoles("""{"roles": ["USER", "MANAGER"]}""").andExpect(status().isOk)

        asAdmin(delete("/api/v1/admin/roles/MANAGER")).andExpect(status().isConflict)
        assertThat(roleRepository.existsByName("MANAGER")).isTrue()

        assignRoles("""{"roles": ["USER"]}""").andExpect(status().isOk)
        asAdmin(delete("/api/v1/admin/roles/MANAGER")).andExpect(status().isNoContent)
        assertThat(roleRepository.existsByName("MANAGER")).isFalse()
        asAdmin(get("/api/v1/admin/roles")).andExpect(jsonPath("$[*].name", not(hasItem("MANAGER"))))
    }

    @Test
    fun `deleting a role that does not exist answers 404`() {
        asAdmin(delete("/api/v1/admin/roles/GHOST")).andExpect(status().isNotFound)
    }

    @Test
    fun `a role's description can be changed`() {
        createRole("MANAGER").andExpect(status().isCreated)
        asAdmin(patch("/api/v1/admin/roles/MANAGER").content("""{"description": "Runs the shop"}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.description").value("Runs the shop"))
    }

    @Test
    fun `role names are checked when built`() {
        assertThat(Role.of("ADMIN")).isSameAs(Role.ADMIN)
        listOf("", "manager", "1ROLE", "ROLE-X", "A".repeat(51)).forEach { name ->
            assertThatThrownBy { Role.of(name) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
