package kz.innlab.starter

import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.notification.model.DeviceToken
import kz.innlab.starter.notification.model.NotificationHistory
import kz.innlab.starter.notification.model.NotificationStatus
import kz.innlab.starter.notification.model.NotificationTopic
import kz.innlab.starter.notification.model.NotificationType
import kz.innlab.starter.notification.model.Platform
import kz.innlab.starter.notification.model.PushTargetType
import kz.innlab.starter.notification.repository.DeviceTokenRepository
import kz.innlab.starter.notification.repository.NotificationHistoryRepository
import kz.innlab.starter.notification.repository.NotificationTopicRepository
import kz.innlab.starter.notification.service.PushService
import kz.innlab.starter.notification.service.PushTarget
import kz.innlab.starter.notification.service.StalePushTargetException
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.Role
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.until
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.anyList
import org.mockito.Mockito.anyMap
import org.mockito.Mockito.anyString
import org.mockito.Mockito.`when`
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.ArgumentMatchers.anyList as anyListOf
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration

@SpringBootTest
@AutoConfigureMockMvc
class NotificationIntegrationTest {

    @MockitoBean
    private lateinit var pushService: PushService

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var userRepository: UserRepository

    @Autowired
    private lateinit var refreshTokenRepository: RefreshTokenRepository

    @Autowired
    private lateinit var deviceTokenRepository: DeviceTokenRepository

    @Autowired
    private lateinit var notificationHistoryRepository: NotificationHistoryRepository

    @Autowired
    private lateinit var notificationTopicRepository: NotificationTopicRepository

    @Autowired
    private lateinit var tokenService: TokenService

    private lateinit var accessToken: String
    private lateinit var adminToken: String
    private lateinit var testUser: User

    @BeforeEach
    fun setUp() {
        // Bulk delete: a dispatch still running from the previous test bumps the row's version,
        // and the entity-by-entity deleteAll() then fails its optimistic-lock check.
        notificationHistoryRepository.deleteAllInBatch()
        deviceTokenRepository.deleteAll()
        notificationTopicRepository.deleteAll()
        refreshTokenRepository.deleteAll()
        userRepository.deleteAll()

        testUser = userRepository.save(
            User(email = "test@example.com").also {
                it.providers.add(AuthProvider.LOCAL)
            }
        )
        accessToken = tokenService.generateAccessToken(testUser.id, setOf(Role.USER))
        adminToken = tokenService.generateAccessToken(testUser.id, setOf(Role.USER, Role.ADMIN))

        // Stub PushService methods
        `when`(pushService.sendToToken(anyString(), anyString(), anyString(), anyMap())).thenReturn("mock-message-id")
        `when`(pushService.sendMulticast(anyList(), anyString(), anyString(), anyMap())).thenReturn(emptyList())
        `when`(pushService.sendToFid(anyString(), anyString(), anyString(), anyMap())).thenReturn("mock-message-id")
        `when`(pushService.sendMulticastToTargets(anyListOf(), anyString(), anyString(), anyMap())).thenReturn(emptyList())
        `when`(pushService.sendToTopic(anyString(), anyString(), anyString(), anyMap())).thenReturn("mock-message-id")
    }

    private fun authHeader() = "Bearer $accessToken"

    // --- Token Registration ---

    @Test
    fun `registerToken returns 201 with token details`() {
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "test-fcm-token-1", "deviceId": "device-1"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.platform").value("ANDROID"))
            .andExpect(jsonPath("$.deviceId").value("device-1"))
            .andExpect(jsonPath("$.fcmToken").value("test-fcm-token-1"))
    }

    @Test
    fun `registerToken upserts on same deviceId`() {
        // Register first token
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "old-token", "deviceId": "device-1"}""")
        )
            .andExpect(status().isCreated)

        // Register again with same deviceId but new fcmToken
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "new-token", "deviceId": "device-1"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.fcmToken").value("new-token"))

        // Should only have 1 token
        mockMvc.perform(
            get("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
    }

    @Test
    fun `registerToken max tokens exceeded returns 409`() {
        // Register 5 tokens (max-per-user=5)
        for (i in 1..5) {
            mockMvc.perform(
                post("/api/v1/notifications/tokens")
                    .header("Authorization", authHeader())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"platform": "ANDROID", "fcmToken": "token-$i", "deviceId": "device-$i"}""")
            )
                .andExpect(status().isCreated)
        }

        // 6th should fail
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "token-6", "deviceId": "device-6"}""")
        )
            .andExpect(status().isConflict)
    }

    // --- Token Listing ---

    @Test
    fun `listTokens returns all user tokens`() {
        // Register 2 tokens
        for (i in 1..2) {
            mockMvc.perform(
                post("/api/v1/notifications/tokens")
                    .header("Authorization", authHeader())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"platform": "ANDROID", "fcmToken": "token-$i", "deviceId": "device-$i"}""")
            )
                .andExpect(status().isCreated)
        }

        mockMvc.perform(
            get("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(2))
    }

    // --- Token Deletion ---

    @Test
    fun `deleteToken removes specific token`() {
        // Register 2 tokens
        for (i in 1..2) {
            mockMvc.perform(
                post("/api/v1/notifications/tokens")
                    .header("Authorization", authHeader())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"platform": "ANDROID", "fcmToken": "token-$i", "deviceId": "device-$i"}""")
            )
                .andExpect(status().isCreated)
        }

        // Delete device-1
        mockMvc.perform(
            delete("/api/v1/notifications/tokens/device-1")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isNoContent)

        // Should have 1 remaining
        mockMvc.perform(
            get("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
    }

    @Test
    fun `deleteAllTokens removes all user tokens`() {
        // Register 2 tokens
        for (i in 1..2) {
            mockMvc.perform(
                post("/api/v1/notifications/tokens")
                    .header("Authorization", authHeader())
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"platform": "ANDROID", "fcmToken": "token-$i", "deviceId": "device-$i"}""")
            )
                .andExpect(status().isCreated)
        }

        // Delete all
        mockMvc.perform(
            delete("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isNoContent)

        // Should have 0
        mockMvc.perform(
            get("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(0))
    }

    // --- Send Endpoints ---

    private fun registerDeviceToken(
        fcmToken: String,
        deviceId: String,
        targetType: PushTargetType = PushTargetType.TOKEN
    ) {
        deviceTokenRepository.save(DeviceToken(testUser.id, Platform.ANDROID, fcmToken, deviceId, targetType))
    }

    @Test
    fun `sendToToken returns 202 Accepted for own token`() {
        registerDeviceToken("test-token", "device-1")

        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "test-token", "title": "Test", "body": "Test body"}""")
        )
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.notificationId").exists())
    }

    @Test
    fun `sendToToken returns 403 for token not owned by caller`() {
        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "someone-elses-token", "title": "Test", "body": "Test body"}""")
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `sendMulticast returns 202 Accepted for own tokens`() {
        registerDeviceToken("t1", "device-1")
        registerDeviceToken("t2", "device-2")

        mockMvc.perform(
            post("/api/v1/notifications/send/multicast")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tokens": ["t1", "t2"], "title": "Test", "body": "Test body"}""")
        )
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.notificationId").exists())
    }

    @Test
    fun `sendMulticast returns 403 when any token is foreign`() {
        registerDeviceToken("t1", "device-1")

        mockMvc.perform(
            post("/api/v1/notifications/send/multicast")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tokens": ["t1", "foreign"], "title": "Test", "body": "Test body"}""")
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun `sendToTopic requires existing topic`() {
        mockMvc.perform(
            post("/api/v1/notifications/send/topic")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topic": "nonexistent", "title": "Test", "body": "Body"}""")
        )
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `sendToTopic returns 202 for existing topic as admin`() {
        notificationTopicRepository.save(NotificationTopic("news"))

        mockMvc.perform(
            post("/api/v1/notifications/send/topic")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topic": "news", "title": "Test", "body": "Body"}""")
        )
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.notificationId").exists())
    }

    @Test
    fun `sendToTopic returns 403 for regular user`() {
        notificationTopicRepository.save(NotificationTopic("news"))

        mockMvc.perform(
            post("/api/v1/notifications/send/topic")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"topic": "news", "title": "Test", "body": "Body"}""")
        )
            .andExpect(status().isForbidden)
    }

    // --- Topic administration ---

    @Test
    fun `createTopic accepts a valid name`() {
        mockMvc.perform(
            post("/api/v1/admin/topics")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name": "product-updates"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.name").value("product-updates"))
    }

    @Test
    fun `createTopic rejects a blank name`() {
        // The endpoint took a raw Map before, so @Valid never ran on it.
        mockMvc.perform(
            post("/api/v1/admin/topics")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name": "  "}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.status").value(400))
    }

    @Test
    fun `createTopic rejects characters FCM does not allow`() {
        mockMvc.perform(
            post("/api/v1/admin/topics")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name": "bad name/with slashes"}""")
        )
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `createTopic rejects a missing name field`() {
        mockMvc.perform(
            post("/api/v1/admin/topics")
                .header("Authorization", "Bearer $adminToken")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
        )
            .andExpect(status().isBadRequest)
    }

    // --- History ---

    @Test
    fun `getHistory returns paginated results`() {
        // Create 3 history records directly
        for (i in 1..3) {
            val history = NotificationHistory(testUser.id, NotificationType.SINGLE, "token-$i", "Title $i", "Body $i")
            history.status = NotificationStatus.SENT
            notificationHistoryRepository.save(history)
        }

        // First page of 2
        val result = mockMvc.perform(
            get("/api/v1/notifications/history")
                .param("size", "2")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(2))
            .andReturn()

        // Extract cursor from last item (UUID v7 is time-ordered)
        val body = result.response.contentAsString
        val mapper = tools.jackson.databind.json.JsonMapper.builder().build()
        val items = mapper.readTree(body)
        val cursorId = items.get(1).get("id").asString()

        // Second page using cursor
        mockMvc.perform(
            get("/api/v1/notifications/history")
                .param("cursor", cursorId)
                .param("size", "2")
                .header("Authorization", authHeader())
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.length()").value(1))
    }

    // --- Authentication ---

    @Test
    fun `unauthenticated request returns 401`() {
        mockMvc.perform(get("/api/v1/notifications/tokens"))
            .andExpect(status().isUnauthorized)
    }

    @Test
    fun `push body over the size limit is rejected`() {
        registerDeviceToken("big-token", "device-big")
        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "big-token", "title": "T", "body": "${"x".repeat(2001)}"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `push data values over the size limit are rejected`() {
        registerDeviceToken("data-token", "device-data")
        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "data-token", "title": "T", "body": "B", "data": {"k": "${"x".repeat(1025)}"}}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `an oversized FCM token is rejected at registration`() {
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "${"t".repeat(513)}", "deviceId": "d"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `a library exception message is not echoed to the client`() {
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "NOKIA", "fcmToken": "t", "deviceId": "d"}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("Invalid request"))
    }

    // --- Firebase Installation IDs ---

    // Dispatch is async and saves the history row last; waiting for that keeps it from racing
    // the next test's cleanup.
    private fun awaitDispatched() {
        await atMost Duration.ofSeconds(5) until {
            notificationHistoryRepository.findAll().all { it.status != NotificationStatus.PENDING }
        }
    }

    @Test
    fun `registerToken defaults to a registration token and records an FID when told`() {
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "plain-token", "deviceId": "device-1"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.tokenType").value("TOKEN"))

        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "IOS", "fcmToken": "installation-id", "deviceId": "device-2", "tokenType": "fid"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.tokenType").value("FID"))

        val stored = deviceTokenRepository.findByFcmToken("installation-id")!!
        kotlin.test.assertEquals(PushTargetType.FID, stored.targetType)
    }

    @Test
    fun `registerToken rejects an unknown token type`() {
        mockMvc.perform(
            post("/api/v1/notifications/tokens")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform": "ANDROID", "fcmToken": "t", "deviceId": "d", "tokenType": "APNS"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `sendToToken sends to a registered FID as an FID`() {
        registerDeviceToken("installation-id", "device-1", PushTargetType.FID)

        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "installation-id", "title": "T", "body": "B"}""")
        ).andExpect(status().isAccepted)

        awaitDispatched()
        verify(pushService).sendToFid("installation-id", "T", "B", emptyMap())
        verify(pushService, never()).sendToToken(anyString(), anyString(), anyString(), anyMap())
    }

    @Test
    fun `sendMulticast to tokens and FIDs passes each with its type`() {
        registerDeviceToken("t1", "device-1")
        registerDeviceToken("installation-id", "device-2", PushTargetType.FID)

        mockMvc.perform(
            post("/api/v1/notifications/send/multicast")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tokens": ["t1", "installation-id"], "title": "T", "body": "B"}""")
        ).andExpect(status().isAccepted)

        awaitDispatched()
        verify(pushService).sendMulticastToTargets(
            listOf(PushTarget("t1", PushTargetType.TOKEN), PushTarget("installation-id", PushTargetType.FID)),
            "T", "B", emptyMap()
        )
    }

    @Test
    fun `a token-only multicast still goes through sendMulticast`() {
        registerDeviceToken("t1", "device-1")
        registerDeviceToken("t2", "device-2")

        mockMvc.perform(
            post("/api/v1/notifications/send/multicast")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tokens": ["t1", "t2"], "title": "T", "body": "B"}""")
        ).andExpect(status().isAccepted)

        awaitDispatched()
        verify(pushService).sendMulticast(listOf("t1", "t2"), "T", "B", emptyMap())
    }

    @Test
    fun `an FID cannot subscribe to a topic`() {
        notificationTopicRepository.save(NotificationTopic("news"))
        registerDeviceToken("installation-id", "device-1", PushTargetType.FID)

        mockMvc.perform(
            post("/api/v1/notifications/topics/news/subscribe")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "installation-id"}""")
        ).andExpect(status().isBadRequest)

        verify(pushService, never()).subscribeToTopic(anyList(), anyString())
    }

    // --- Stale targets reported through the port ---

    @Test
    fun `a single send to a stale target removes the token and records FAILED`() {
        registerDeviceToken("dead-token", "device-1")
        registerDeviceToken("live-token", "device-2")
        `when`(pushService.sendToToken(anyString(), anyString(), anyString(), anyMap()))
            .thenThrow(StalePushTargetException("dead-token"))

        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "dead-token", "title": "T", "body": "B"}""")
        ).andExpect(status().isAccepted)

        awaitDispatched()
        assertEquals(NotificationStatus.FAILED, notificationHistoryRepository.findAll().single().status)
        assertEquals(listOf("live-token"), deviceTokenRepository.findAll().map { it.fcmToken })
    }

    @Test
    fun `a single send that fails for another reason keeps the token`() {
        registerDeviceToken("live-token", "device-1")
        `when`(pushService.sendToToken(anyString(), anyString(), anyString(), anyMap()))
            .thenThrow(IllegalStateException("provider unavailable"))

        mockMvc.perform(
            post("/api/v1/notifications/send/token")
                .header("Authorization", authHeader())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"token": "live-token", "title": "T", "body": "B"}""")
        ).andExpect(status().isAccepted)

        awaitDispatched()
        assertEquals(NotificationStatus.FAILED, notificationHistoryRepository.findAll().single().status)
        assertEquals(listOf("live-token"), deviceTokenRepository.findAll().map { it.fcmToken })
    }
}
