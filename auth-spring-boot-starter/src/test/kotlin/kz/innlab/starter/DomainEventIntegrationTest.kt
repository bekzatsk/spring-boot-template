package kz.innlab.starter

import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.user.event.UserRegisteredEvent
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** The default DomainEventPublisher delivers through Spring application events, after commit. */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class DomainEventIntegrationTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var userRepository: UserRepository

    @Autowired
    private lateinit var refreshTokenRepository: RefreshTokenRepository

    @Autowired
    private lateinit var events: ApplicationEvents

    @BeforeEach
    fun cleanUp() {
        refreshTokenRepository.deleteAll()
        userRepository.deleteAll()
    }

    private fun register(email: String) = mockMvc.perform(
        post("/api/v1/auth/local/register")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"email": "$email", "password": "SecurePass123"}""")
    )

    @Test
    fun `sign-up raises one user registered event carrying the id, not the email`() {
        register("events@example.com").andExpect(status().isCreated)

        val user = userRepository.findByEmail("events@example.com")!!
        val raised = events.stream(UserRegisteredEvent::class.java).toList()
        assertThat(raised).hasSize(1)
        assertThat(raised.single().userId).isEqualTo(user.id)
        assertThat(raised.single().provider).isEqualTo(AuthProvider.LOCAL)
        assertThat(raised.single().byAdmin).isFalse()
        assertThat(raised.single().toString()).doesNotContain("events@example.com")
    }

    @Test
    fun `a refused sign-up raises nothing`() {
        register("twice@example.com").andExpect(status().isCreated)
        events.clear()

        register("twice@example.com").andExpect(status().isConflict)

        assertThat(events.stream(UserRegisteredEvent::class.java).count()).isZero()
    }
}
