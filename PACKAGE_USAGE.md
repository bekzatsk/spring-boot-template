# Package Usage — `auth-spring-boot-starter` and `notification-spring-boot-starter`

Reference for consuming the starters from another Spring Boot project: how beans are exported, and the full catalog of injectable **services**, **repositories**, **models**, **enums**, and **pluggable interfaces**.

> For install / config properties see [INSTALL_INSTRUCTION.md](INSTALL_INSTRUCTION.md) and [README.md](README.md). This file is the API surface reference.

---

## 1. How beans reach your project

Two artifacts, one version (`0.2.3`):

```xml
<dependency>
  <groupId>kz.innlab</groupId>
  <artifactId>auth-spring-boot-starter</artifactId>
  <version>0.2.3</version>
</dependency>
<!-- Only for push, topics, preferences, notification history or the mail API / IMAP inbox -->
<dependency>
  <groupId>kz.innlab</groupId>
  <artifactId>notification-spring-boot-starter</artifactId>
  <version>0.2.3</version>
</dependency>
```

Gradle (Kotlin DSL):

```kotlin
implementation("kz.innlab:auth-spring-boot-starter:0.2.3")
implementation("kz.innlab:notification-spring-boot-starter:0.2.3") // only for push / mail API
```

Gradle (Groovy DSL):

```groovy
implementation 'kz.innlab:auth-spring-boot-starter:0.2.3'
implementation 'kz.innlab:notification-spring-boot-starter:0.2.3' // only for push / mail API
```

| Artifact | Auto-configuration (`META-INF/spring/…AutoConfiguration.imports`) | Packages |
|----------|------------------------------------------------------------------|----------|
| `auth-spring-boot-starter` | `AuthAutoConfiguration`, `CoreDefaultsAutoConfiguration` | `kz.innlab.starter.authentication`, `.user`, `.shared`, `.config`, `.autoconfigure` |
| `notification-spring-boot-starter` | `NotificationAutoConfiguration` (after `AuthAutoConfiguration`, before `CoreDefaultsAutoConfiguration`) | `kz.innlab.starter.notification` |

Nothing is component-scanned: each auto-configuration declares its beans as `@Bean` methods with
`@ConditionalOnMissingBean`. `@AutoConfigurationPackage("kz.innlab.starter")` makes the entities and
repositories of both artifacts part of your JPA persistence unit. **Adding a dependency** is all it
takes; the types in §2 *Notifications & Mail* and the notification rows of §3–§6 exist only with
`notification-spring-boot-starter`.

Inject any of them by type:

```kotlin
@Service
class MyService(
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val tokenService: TokenService,
    private val refreshTokenService: RefreshTokenService,
    private val mailService: MailService,   // notification-spring-boot-starter
)
```

**Rules:**
- Keep your app's base package **outside** `kz.innlab.starter` (use your own, e.g. `com.example.app`).
- All listed types are `public` (Kotlin default). Nothing is `internal`.
- Override any pluggable default by declaring your own `@Bean` — starter backs off via `@ConditionalOnMissingBean` (see §6).

---

## 2. Services

### Auth & Account

| Service | Method | Returns / Notes |
|---------|--------|-----------------|
| **UserService** | `findById(id)` | `User` (throws if missing). `createUserByAdmin` and the `findOrCreate*` / `register` methods remain as `@Deprecated` delegates until the next minor release. |
| **UserProvisioningService** | `findOrCreateGoogleUser(providerId, email, name?, picture?)`, `linkGoogleAccount(userId, providerId, email)` | `User`. Idempotent link/create. |
| | `findOrCreateAppleUser(...)` | `User`. |
| | `findOrCreatePhoneUser(phoneE164)` | `User` (`email=""`). Respects `registration.enabled`. Expects E.164. |
| | `findOrCreateEmailOtpUser(email)` | `User`, after the code proved ownership of the address. |
| | `findOrCreateTelegramUser(telegramUserId, telegramUsername?, phoneE164?)`, `telegramUserHasPhone(telegramUserId)` | `User`. |
| | `register(user, provider)` | `User`. Asks `RegistrationPolicy`, raises `UserRegisteredEvent`. |
| **LocalAuthService** | `register(email, rawPassword, name?)` | `AuthResponse`. Honors `registration.enabled` + `email-verification.enabled`. |
| | `login(email, rawPassword)` | `AuthResponse`. 401 on bad creds. |
| **TokenService** | `generateAccessToken(userId, roles, requiredActions=emptySet())` | `String` (signed JWT). |
| **RefreshTokenService** | `createToken(user)` | `String` (raw refresh token; hash persisted). |
| | `rotate(rawToken)` | `Pair<User, String>`. Reuse-detection + 10s grace (409). |
| | `revoke(rawToken)` | `Unit`. Idempotent. |
| **PasswordRecoveryService** | `requestPasswordReset(email)` | `UUID` (anti-enumeration: a decoy id for unknown addresses). |
| | `resetPassword(verificationId, email, code, newPassword)` | Revokes all refresh tokens. |
| | `verifyEmail(email, verificationId, code)` | Clears `VERIFY_EMAIL` action. |
| | `resendEmailVerification(email)` | `UUID`. Rate-limited 1/60s. |
| **AccountManagementService** | `changePassword(userId, currentPassword, newPassword)` | Authenticated. The recovery methods above remain here as `@Deprecated` delegates until the next minor release. |
| | `requestEmailChange(userId, newEmail, proof)` / `verifyEmailChange(userId, verificationId, code)` | OTP email change. |
| | `requestPhoneChange(userId, phone, proof)` / `verifyPhoneChange(userId, verificationId, phone, code)` | OTP phone change. |
| **ReauthenticationService** | `requestReauthCode(userId)` | `ReauthCodeResponse`: a REAUTH code to the email, or the phone. |
| | `requireReauthentication(user, proof)` / `checkCurrentPassword(user, password)` | The policy behind email/phone change and change-password. |
| **CodeDispatcher** | `sendEmail(to, code, purpose, mode)` / `sendPhone(phoneE164, code, verificationId, mode)` | Every code send: after commit, `BACKGROUND` on `authStarterTaskExecutor`, failures logged. |
| | `requestPhoneChange(userId, phone)` / `verifyPhoneChange(userId, verificationId, phone, code)` | OTP phone change. |
| **AdminUserService** | `createUser(adminId, email, rawPassword, name?, roles?, temporary)` — bypasses `registration.enabled`, email taken → `IllegalStateException` (409); `list(query?, pageable)` → `Page<User>`; `findById(id)`; `updatePassword/​updateEmail/​updatePhone/​updateProfile/​updateRoles(adminId, targetId, …)`; `deleteUser(adminId, targetId)` | Writes `admin_audit_log`. Last-admin guardrails. |

### OAuth / Phone / Telegram (social)

| Service | Method | Notes |
|---------|--------|-------|
| **GoogleOAuth2Service** | `authenticate(idToken, name?, picture?)` → `AuthResponse` | Verifies Google ID token. |
| **AppleOAuth2Service** | `authenticate(AppleAuthRequest)` → `AuthResponse` | |
| **PhoneOtpService** | `sendOtp(rawPhone)` → `OtpSendResult`; `verifyOtp(verificationId, rawPhone, code)` → `AuthResponse` | Normalizes to E.164. |
| **SmsVerificationService** | `sendCode(phoneE164)` → `OtpSendResult`; `verifyCode(verificationId, phoneE164, code)` → `Boolean` | Rate-limited 60s. |
| **VerificationCodeService** | `createCode(identifier, purpose, newValue?, userId?)` → `Pair<UUID,String>`; `verifyCode(verificationId, identifier, purpose, code)` → `VerificationCode` | Generic OTP store. Hashed, 15m TTL, 3 attempts. |
| **TelegramAuthService** | `initSession(ip?)`, `verifyCode(sessionId, code)`, `resendCode(sessionId)`, `getSessionStatus(sessionId)` | `message` texts from the replaceable `TelegramAuthMessages` bean. Its webhook handlers are deprecated delegates. |
| **TelegramBotConversation** | `handleWebhookStart/​Contact/​Text/​Default/​Help` | The bot's dialog, called by `TelegramWebhookController`. Bot texts from `TelegramBotMessages`. |
| **OtpDeliveryService** | `sendCode(phoneE164, code)` | Orchestrates WhatsApp → SMS fallback. |

### Notifications & Mail (`notification-spring-boot-starter`)

| Service | Method | Notes |
|---------|--------|-------|
| **NotificationService** | `sendToToken/​sendMulticast/​sendToTopic(userId, …, title, body, data)` → `UUID?`; `getHistory(userId, cursor?, size)` | |
| **DeviceTokenService** | `register(userId, platform, fcmToken, deviceId)`, `deleteByDeviceId`, `deleteAllByUser`, `listByUser`, `cleanupStaleTokens` | |
| **TopicService** | `createTopic/​deleteTopic/​validateTopicExists(name)`, `subscribe/​unsubscribe(token, topicName)` | |
| **NotificationPreferenceService** | `isChannelEnabled(userId, channel)`, `getPreferences(userId)`, `updatePreferences(userId, updates)` | |
| **MailService** (interface) | `send(to, subject, textBody?, htmlBody?, attachments)`; `sendEmail(userId, to, subject, …)` → `UUID` (tracked in `mail_history`) | See §6. `sendEmail` applies the per-user quota and attachment caps (`app.mail.limits.*`) itself. |
| **MailboxReader** (interface) | `listInbox(offset, size, unreadOnly)`, `getMessage(n)`, `markRead/​markUnread(n)` | Default `ImapService` (bean `imapService`, requires IMAP config); declare your own bean to read through another API. |

---

## 3. Repositories

All `JpaRepository<Entity, UUID>` — you get `findById/save/delete/findAll` plus:

| Repository | Custom methods |
|-----------|----------------|
| **UserRepository** | `findByEmail`, `findByPhone`, `findByAppleProviderId`, `findByTelegramUserId`, `search(q, pageable)`, `countAdmins()` |
| **RefreshTokenRepository** | `findByTokenHash`, `findByReplacedByTokenHash`, `deleteAllByUser(user)` |
| **VerificationCodeRepository** | `existsByIdentifierAndPurposeAndCreatedAtAfter`, `deleteAllByIdentifierAndPurpose`, `deleteExpiredOrUsed(cutoff)` |
| **SmsVerificationRepository** | `existsByPhoneAndCreatedAtAfter`, `deleteAllByPhone`, `findActiveByPhone`, `deleteExpiredOrUsed` |
| **TelegramAuthSessionRepository** | `findBySessionId`, `findFirstByTelegramUserIdAndStatusOrderByCreatedAtDesc`, `countByIpAddressAndCreatedAtAfter`, `countByTelegramUserIdAndCreatedAtAfter`, `deleteExpired` |
| **DeviceTokenRepository** ⁿ | `findByUserId`, `findByUserIdAndDeviceId`, `deleteByFcmToken`, `deleteAllByFcmTokenIn` |
| **NotificationHistoryRepository** ⁿ | `findByUserIdBeforeCursor(...)`, `findByUserIdLatest(...)` |
| **NotificationTopicRepository** ⁿ | `findByName`, `existsByName` |
| **NotificationPreferenceRepository** ⁿ | `findByUserId`, `findByUserIdAndChannel` |
| **MailHistoryRepository** ⁿ | `findByUserId(userId)` |
| **AdminAuditLogRepository** | `findByAdminIdOrderByCreatedAtDesc`, `findByTargetIdOrderByCreatedAtDesc` |

---

## 4. Models (entities, schema `auth`)

| Entity | Table | Key fields |
|--------|-------|-----------|
| **User** | `users` | `email`, `name?`, `picture?`, `passwordHash?`, `passwordTemporary`, `emailVerified`, `phone?`, `telegramUserId?`, `telegramUsername?`, `providers: Set<AuthProvider>`, `providerIds: Map`, `roles: Set<Role>`, `requiredActions: Set<RequiredAction>`, `createdAt`, `updatedAt` |
| **RefreshToken** | `refresh_tokens` | `user`, `tokenHash`, `expiresAt`, `revoked`, `usedAt?`, `replacedByTokenHash?` |
| **VerificationCode** | `verification_codes` | `identifier`, `purpose`, `codeHash`, `expiresAt`, `newValue?`, `userId?`, `used`, `attempts` |
| **SmsVerification** | `sms_verifications` | `phone`, `codeHash`, `expiresAt`, `used`, `attempts` |
| **TelegramAuthSession** | `telegram_auth_sessions` | `sessionId`, `status`, `codeHash?`, `attempts`, `telegramUserId?`, `telegramChatId?`, `phone?`, `ipAddress?`, `verifiedAt?` |
| **DeviceToken** ⁿ | `device_tokens` | `userId`, `platform`, `fcmToken`, `deviceId` |
| **NotificationHistory** ⁿ | `notification_history` | `userId`, `type`, `recipient`, `title`, `body`, `data?`, `status` |
| **NotificationTopic** ⁿ | `notification_topics` | `name` |
| **NotificationPreference** ⁿ | `notification_preferences` | `userId`, `channel`, `enabled` |
| **MailHistory** ⁿ | `mail_history` | `userId`, `toAddress`, `subject`, `textBody?`, `htmlBody?`, `hasAttachments`, `status`, `attempts` |
| **AdminAuditLog** | `admin_audit_log` | `adminId`, `action`, `targetId?`, `before?`, `after?` |

All extend `BaseEntity` (UUID v7 PK via `Persistable`).

ⁿ — class in `notification-spring-boot-starter`. Its tables are created by the core's migrations, so
they exist in the `auth` schema even without that dependency.

---

## 5. Enums

| Enum | Values |
|------|--------|
| **Role** (a class, not an enum) | `USER`, `ADMIN` constants; other roles at runtime via `RoleService` |
| **AuthProvider** | `GOOGLE`, `APPLE`, `LOCAL`, `TELEGRAM` |
| **RequiredAction** | `UPDATE_PASSWORD`, `VERIFY_EMAIL`, `VERIFY_PHONE` |
| **VerificationPurpose** | `FORGOT_PASSWORD`, `CHANGE_EMAIL`, `CHANGE_PHONE`, `VERIFY_EMAIL` |
| **TelegramSessionStatus** | `PENDING`, `PHONE_REQUESTED`, `CODE_SENT`, `VERIFIED`, `EXPIRED` |
| **Platform** | `ANDROID`, `IOS`, `WEB` |
| **NotificationChannel** | `PUSH`, `EMAIL` |
| **NotificationType** | `SINGLE`, `MULTICAST`, `TOPIC` |
| **NotificationStatus** / **MailStatus** | `PENDING`, `SENT`, `FAILED` |

---

## 6. Pluggable interfaces (override the console defaults)

Declare your own `@Bean` — starter's default backs off automatically.

| Interface | Method | Default bean |
|-----------|--------|--------------|
| **SmsService** | `sendCode(phone, code)` | `ConsoleSmsService` (logs). `TwilioSmsService` via config. |
| **WhatsAppService** | `sendCode(phone, code)` | **none** (optional; OtpDeliveryService injects `Optional`). Must throw on failure for SMS fallback. |
| **EmailService** | `sendCode(to, code, purpose)` — called after commit, may block and throw (see KDoc) | With notification and mail enabled: `smtpMailService` / `externalMailService` (`@Fallback`, your bean wins). Core only: `SmtpEmailService` (`app.mail.enabled=true` + `spring-boot-starter-mail`), else `ConsoleEmailService` (logs). |
| **DeviceRegistrationRevoker** | `revokeAllFor(userId)` | `deviceTokenService` with notification (`@Fallback`), else `NoOpDeviceRegistrationRevoker`. |
| **AuthorizationRulesCustomizer** | `customize(rules: AuthorizeHttpRequestsDsl)` — URL rules after the admin rules, before every `permitAll` | none in the core; notification registers `notificationAuthorizationRules`. |
| **MailService** ⁿ | `send(...)`, `sendEmail(...)` | `ConsoleMailService` / `SmtpMailService` / `ExternalMailService` by config. |
| **PushService** ⁿ | `sendToToken/​sendMulticast/​sendToTopic/​subscribeToTopic` | `FirebasePushService` when `app.firebase.enabled=true`. A single send reports a dead target by throwing `StalePushTargetException`; multicast returns them. |
| **TelegramBotService** | `sendMessage(chatId, text)`, `requestContact(chatId, text, buttonText)`, `sendMessageRemovingKeyboard(chatId, text)` | console default. |

```kotlin
@Configuration
class MyProviders {
    @Bean
    fun emailService(): EmailService = object : EmailService {
        override fun sendCode(to: String, code: String, purpose: String) { /* SendGrid */ }
    }
}
```

---

## 7. Key DTOs

```kotlin
data class AuthResponse(
    val accessToken: String,
    val refreshToken: String,
    val requiredActions: List<String> = emptyList()
)

data class OtpSendResult(
    val verificationId: UUID,
    val resendAvailableAt: Instant,   // when a new code may be requested
    val retryAfterSeconds: Long       // cooldown length (for countdown UI)
)
```

---

## 8. Recipes

### Create user without registration, then issue tokens

```kotlin
@Service
class Onboarding(
    private val adminUserService: AdminUserService,
    private val tokenService: TokenService,
    private val refreshTokenService: RefreshTokenService
) {
    @Transactional
    fun createAndLogin(adminId: UUID, email: String, password: String, name: String? = null): AuthResponse {
        // Audited under adminId; needs a recent login of the calling admin (none needed without a caller).
        val user = adminUserService.createUser(adminId, email, password, name, setOf(Role.USER), temporary = false)
        val access = tokenService.generateAccessToken(user.id, user.roles, user.requiredActions)
        val refresh = refreshTokenService.createToken(user)
        return AuthResponse(access, refresh, user.requiredActions.map { it.name })
    }
}
```

### Phone user (no email)

```kotlin
import kz.innlab.starter.authentication.service.normalizeToE164

@Transactional
fun createPhoneUserAndLogin(rawPhone: String): AuthResponse {
    val phoneE164 = normalizeToE164(rawPhone)                 // "+77011234567"
    val user = userProvisioningService.findOrCreatePhoneUser(phoneE164)  // idempotent; email=""
    val access = tokenService.generateAccessToken(user.id, user.roles, user.requiredActions)
    val refresh = refreshTokenService.createToken(user)
    return AuthResponse(access, refresh, user.requiredActions.map { it.name })
}
```

> Cookie mode (`app.auth.cookie.enabled=true`): any controller returning `AuthResponse` gets `Set-Cookie` automatically via `AuthResponseCookieAdvice` — no extra code.

---

## 9. Gotchas

- **`findOrCreatePhoneUser` / social creators respect `registration.enabled`** → throw when registration is closed. `AdminUserService.createUser` **bypasses** it (admin-trusted).
- **Phone users have `email = ""`, not `null`** (partial unique index `WHERE email != ''`).
- **Always normalize phone** with `normalizeToE164()` before `findOrCreatePhoneUser` / `findByPhone` — else duplicates.
- **Access control is via `requiredActions`** (JWT claim + `RequiredActionFilter`), not the `emailVerified` flag directly.
- **Your migrations** go in `classpath:db/migration`; starter's are `classpath:db/migration-auth` (schema `auth`) via a separate `authFlyway` bean, and the notification module's `classpath:db/migration-notification` (schema `notification`) via `notificationFlyway` — don't mix.
- **Protect any endpoint you build** that creates users — add a `SecurityFilterChain` with `hasRole("ADMIN")` (see INSTALL §0).
