package kz.innlab.starter

import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.user.model.Role
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * The demo application as it runs locally: its own application.yaml and application-dev.yaml, both
 * starters on the classpath. Only the PostgreSQL datasource is swapped for H2 (the schema comes from
 * the entities, not from the migrations, which the CI migrations job applies to PostgreSQL), so the
 * build needs no Docker.
 */
@SpringBootTest(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:demo;DB_CLOSE_DELAY=-1;INIT=CREATE SCHEMA IF NOT EXISTS AUTH",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.default_schema=auth",
        // the notification entities live in schema notification, which nothing else creates on H2
        "spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true"
    ]
)
@ActiveProfiles("dev")
@AutoConfigureMockMvc
class DemoAppSmokeTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var tokenService: TokenService

    @Test
    fun `health is UP in the dev profile`() {
        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("UP"))
    }

    /** Mapped only because demo-app depends on notification-spring-boot-starter. */
    @Test
    fun `notification endpoints are served`() {
        val token = tokenService.generateAccessToken(UUID.randomUUID(), setOf(Role.USER))
        mockMvc.perform(get("/api/v1/notifications/preferences").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.push").value(true))
        mockMvc.perform(get("/api/v1/notifications/tokens").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
    }
}
