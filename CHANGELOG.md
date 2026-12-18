# Changelog

## 0.2.4

No changes yet.

## 0.2.3 — 2026-12-18

### Added

- `PasswordPolicy` (`kz.innlab.starter.shared.password`): one replaceable rule for every new
  password. The services check it wherever a password is set — `LocalAuthService.register`,
  `AccountManagementService.changePassword`, `PasswordRecoveryService.resetPassword`,
  `AdminUserService.createUser` and `AdminUserService.updatePassword` — before hashing and before
  anything changes, so a consumer calling a service directly cannot skip it. A refusal throws
  `PasswordPolicyViolationException` and answers HTTP 400 with its message in the usual error format.
  The default bean `passwordPolicy` is `LengthPasswordPolicy`; declare your own `PasswordPolicy`
  bean to replace it (a breached-password list, say). See README, "Password policy".
- `app.auth.password.min-length` (default 10, at least 1) and `app.auth.password.max-length`
  (default 128), bound to `PasswordProperties`; a minimum above the maximum fails startup.

### Changed

- **The default minimum password length rose from 8 to 10 characters.** Passwords of 8–9 characters
  set earlier keep working at login: the policy applies only when a password is set. To keep 8, set
  `app.auth.password.min-length=8`.
- The request DTOs (`LocalRegisterRequest`, `ChangePasswordRequest`, `ResetPasswordRequest`,
  `AdminCreateUserRequest`, `AdminUpdatePasswordRequest`) no longer carry `@Size(min = 8, max = 128)`;
  only `PasswordPolicy` checks the length. The error message now names the configured bounds
  (`Password must be 10-128 characters`).
- Constructors of `LocalAuthService`, `AccountManagementService`, `PasswordRecoveryService` and
  `AdminUserService` take a `PasswordPolicy` as their last parameter; this matters only to an
  application that builds those beans by hand.

### Changed (breaking for direct SQL)

- **The notification tables move to their own PostgreSQL schema `notification`.** With
  `notification-spring-boot-starter` on the classpath, the first start on 0.2.3 moves
  `device_tokens`, `notification_history`, `notification_topics`, `notification_preferences` and
  `mail_history` from `auth` to `notification` (`ALTER TABLE … SET SCHEMA`; rows, indexes,
  constraints and the foreign keys to `auth.users` move with them). The module has its own Flyway
  (bean `notificationFlyway`, migrations `classpath:db/migration-notification`, history
  `notification.flyway_schema_history`), run after `authFlyway` and before JPA. The released
  migrations V1–V21 of `migration-auth` are unchanged; an application without the notification
  module keeps the empty tables in `auth`, as before.
  - Queries, reports/BI, `GRANT`s and backups that name `auth.device_tokens`, `auth.mail_history`
    and the other three tables must switch to `notification.*`.
  - The application's database role needs the `CREATE` privilege on the database: Flyway creates
    the `notification` schema, and without it the start fails.
  - A pre-existing, non-empty `notification` schema without a Flyway history stops the start
    (`baselineOnMigrate` is off on purpose: a baseline would mark the move applied and leave the
    tables in `auth`). Rename that schema or move its objects first.
  - Rolling back to 0.2.2 after the move does not work by itself: move the five tables back with
    `ALTER TABLE notification.<table> SET SCHEMA auth;` first (and drop `notification.flyway_schema_history`
    if the move is to run again later).

## 0.2.2 — 2026-12-18

Message broker seams, SOLID fixes and bug fixes. Bean names and URLs are unchanged (`NotificationController`
is split, and its bean name stays with the send endpoints — see **Changed**). Constructors
of some starter classes changed (see **Changed**); this matters only to an application that builds
those beans by hand. A patch release, not a minor one, by the owner's decision: no application uses
0.2.x yet.

### Added

- `StalePushTargetException`: the way a `PushService` reports a dead target from a single send, so
  that the registration is removed with any provider, not only FCM. The contract is in the
  `PushService` KDoc. An existing implementation keeps compiling and working; until it throws this
  exception, its single sends remove nothing.
- **Message broker seams.** The core's `DomainEventPublisher` port carries `user.*` domain
  events (`UserRegisteredEvent`, `UserDeletedEvent`, `UserPasswordChangedEvent`,
  `UserContactChangedEvent`, `UserRolesChangedEvent`). They are published after commit through
  `DomainEvents`. The default delivers them as Spring application events; declare a bean to send them
  to Kafka, RabbitMQ or Redis. The notification module adds `PushJobPublisher` and `MailJobPublisher`
  for push and tracked SMTP mail; a broker listener hands each job to `NotificationDispatcher.dispatch`
  or `MailDispatcher.dispatch`. See README, "Domain Events and Message Brokers".
- `MailTransport`: one send attempt, with `SmtpMailTransport` and `ExternalMailTransport` (beans
  `smtpMailTransport` / `externalMailTransport`). `SmtpMailService` and `ExternalMailService` are now
  thin `TrackedMailService`s over them: history, deferral after commit, `MailJobPublisher`,
  `MailDispatcher` retries and `sendCode` are the same for SMTP and the external HTTP service, and
  `mailDispatcher` / `mailJobPublisher` exist with either.
- `RegistrationPolicy`: one replaceable check behind every self sign-up path (default:
  `app.auth.registration.enabled`).
- `IssuesAuthTokens`: cookie mode now sets cookies for any response body that implements it,
  including a consumer's own DTOs.
- `corsConfigurationSource` and `jwtAuthenticationConverter` are `@ConditionalOnMissingBean` and can
  be replaced.
- `VerificationPurpose.TELEGRAM_LOGIN`; `VerificationCodeService.createCodeForClient` (charges the
  per-client send limit to a given address — for sends a webhook triggers) and `attemptsLeft`.
- `TelegramBotConversation` (bean `telegramBotConversation`): the login bot's dialog — `/start`,
  shared contact, other messages — split out of `TelegramAuthService`, which keeps the session,
  its status, code verification and resend. `TelegramWebhookController` calls it. Declare a bean of
  this name to change the dialog.
- `TelegramAuthMessages` (bean `telegramAuthMessages`, default `DefaultTelegramAuthMessages`): the
  `message` text of the Telegram login API's answers (`/verify` errors, `/resend`), with the
  previous Kazakh text as the default. Declare a bean to replace or translate it.
- `ClientAddressResolver` (bean `clientAddressResolver`, package `kz.innlab.starter.shared.client`):
  the one place the per-client limits — code sends, Telegram login sessions — get the client
  address. The default, `RequestClientAddressResolver`, gives the current request's remote address
  and null outside a request (then the per-client limit does not apply);
  `app.auth.telegram.trust-forwarded-headers` still applies to the Telegram session limit only. Declare a bean to take the
  address from elsewhere, for example for code sends from a job. `ClientAddresses.bucket` groups
  IPv6 by /64, as before.
- `toE164OrNull` in `kz.innlab.starter.shared.util`: E.164 from a number with or without the '+',
  null if invalid (Telegram writes it without).

- `PasswordRecoveryService` (password reset, email verification and its resend, with their decoy
  answers and cooldown) and `ReauthenticationService` (`requestReauthCode`, `requireReauthentication`,
  `checkCurrentPassword`), split out of `AccountManagementService`, which keeps password, email and
  phone changes. Its `requestPasswordReset`, `resetPassword`, `verifyEmail`,
  `resendEmailVerification` and `requestReauthCode` stay as `@Deprecated` delegates until the next
  minor release. New beans `passwordRecoveryService`, `reauthenticationService`, `codeDispatcher`.
- `CodeDispatcher`: the one way a code reaches `EmailService` or `OtpDeliveryService` — after
  commit, on `authStarterTaskExecutor` for the anti-enumeration flows, failures logged. The
  contract of `EmailService` (called outside a transaction, may block and throw) is in its KDoc.
- `UserProvisioningService` (bean `userProvisioningService`): find-or-create of every sign-in
  provider (`findOrCreateGoogleUser`, `linkGoogleAccount`, `findOrCreateAppleUser`,
  `findOrCreatePhoneUser`, `findOrCreateEmailOtpUser`, `findOrCreateTelegramUser`,
  `telegramUserHasPhone`) and `register`, split out of `UserService`, which keeps `findById`.
  Declare a bean of this name to change how sign-in finds or creates users.
- `MailboxReader` (notification): the port behind the admin inbox endpoints (`listInbox`,
  `getMessage`, `markRead`, `markUnread`). `ImapService` implements it and stays the default under
  the bean name `imapService`, now `@ConditionalOnMissingBean(MailboxReader::class)`: declare a
  `MailboxReader` bean to read the mailbox through the Gmail API, Microsoft Graph or another API.
  The MIME walk moved to `MimeMessageParser` and the HTML cleaning to `InboundHtmlSanitizer`
  (both plain objects, not beans), so such a reader can reuse them. `ImapService` builds its
  `Session` once instead of on every call. `GET /api/v1/mail/inbox/{n}` cleans the HTML body with
  `InboundHtmlSanitizer` whatever the reader returns, so a consumer's reader that forgets to clean
  an outside sender's HTML cannot pass it to the admin client.

### Fixed

- An `EmailService` that throws no longer answers 500 to registration, email-code login, email
  change or a re-authentication code request, and every SMS channel failing no longer answers 500
  to phone login or phone change: the code is stored, the failure is logged, the user can request
  another one.
- Cookie mode with `app.auth.cookie.suppress-body-tokens=true` dropped `verificationId` from the
  registration response, so with email verification enabled a browser client could not call
  `POST /verify-email`.
- With `app.firebase.enabled=true`, two `PushService` beans were registered and the console one was
  injected: push notifications never reached FCM.
- `SmtpMailService.send` dropped `htmlBody` and attachments and sent only the text.
- `NotificationDispatcher` held a database transaction open across the FCM call.
- Password reset, change-password and email/phone change revoked sessions through the repository,
  bypassing a consumer's `RefreshTokenRevoker`.
- `NotificationService.sendToTopic` accepted unknown topics when called directly (only the controller
  checked).
- The Telegram Bot API client had no timeouts.
- Telegram login codes bypassed the limits of every other channel: the cross-code guessing budget
  (`app.auth.rate-limit.otp-verify`), the send limits per client and per purpose, and attempts
  recorded outside the caller's transaction. A code that passed while the sign-in then failed
  stayed usable.
- `ExternalMailService.sendEmail` made the HTTP call on the caller's thread, inside its transaction
  if there was one, while `/api/v1/mail/send` answered 202: it now sends after commit through
  `MailJobPublisher`, with retries. A late answer (`MailOutcomeUnknownException`) is not retried, so
  an email is not delivered twice; the row stays `PENDING`.
- `ExternalMailService` dropped attachments silently: the external service's API takes none, so a
  message with attachments is now refused before anything is saved or sent:
  `POST /api/v1/mail/send/with-attachments` answers 400 without charging the sender's quota, and a
  direct `MailService` call gets `UnsupportedOperationException`. `MailService` has a new
  `supportsAttachments` property (default `true`) that the endpoint checks.
- `MailDispatcher` saved the same detached `mail_history` row after every attempt; the row is
  versioned, so after one failed attempt every later save failed the version check, and an email
  that succeeded on retry, or failed for good, stayed `PENDING` with the first attempt count.

### Changed

- `FirebasePushService.sendToToken` / `sendToFid` throw `StalePushTargetException` for a stale target
  (the `FirebaseMessagingException` is its `cause`), and `NotificationDispatcher` no longer reacts to
  `FirebaseMessagingException`. Code that wraps or calls `FirebasePushService` and catches that
  exception for stale targets must catch the new one; a custom `PushService` that lets Firebase's
  exception through must translate it to keep the cleanup.
- The production guard reads its settings from the same typed `@ConfigurationProperties` beans as
  the features, so each default is written once. Property names, the checks and the
  `productionSafetyGuard` bean name are unchanged. New `LegacyConsoleFallbackProperties` binds
  `app.security.allow-console-fallbacks`.
- `NotificationDispatcher.dispatch*` and `MailDispatcher.dispatchEmail` are synchronous; the
  default publishers run them on `authStarterTaskExecutor` as before. Call `dispatch(job)` from a
  broker listener.
- Constructor changes for applications that build these beans by hand: `AuthController`
  (`AuthTokenIssuer` instead of `TokenService`), `AccountManagementService` (`RefreshTokenRevoker`
  and `DomainEvents`), `UserService` (`RegistrationPolicy` and `DomainEvents`), `AdminUserService`
  (`DomainEvents`), `AdminUserController` (no `UserService`), `LocalAuthService` (`UserService`),
  `NotificationService`, `TopicService`, `SmtpMailService` and `ExternalMailService` (a transport,
  `MailJobPublisher`), `MailDispatcher` (a `MailTransport` instead of `JavaMailSender`; `sendDirect`
  removed — `send` covers it). Bean names are unchanged.
- Rules that were copied across services now live on `User`: `changePassword`, `markEmailVerified`,
  `replaceRoles`, `dropUnprovenCredentials`.
- **Telegram login codes live in `VerificationCodeService`** (purpose `TELEGRAM_LOGIN`, identifier
  the Telegram user id; length, lifetime, attempt limit and dev code from `app.auth.telegram.*`).
  `TelegramAuthSession` keeps the session state, `verificationId` and the resend count; migration
  `V21` adds `verification_id` and drops `code_hash`, `attempts`, `max_attempts` from
  `telegram_auth_sessions`. A session waiting for its code during the upgrade answers
  `CODE_NOT_SENT` until a resend. URLs, JSON and the error codes of `TelegramVerifyResponse` are
  unchanged; what differs:
  - a spent guessing budget answers `MAX_ATTEMPTS` (429), even for the right code;
  - `/resend` may answer 429 with `Retry-After` when a send limit is spent;
  - one code per Telegram user a minute: a second session started within a minute gets
    "too many requests" in the bot and stays pending (`/start` it again later), and a newer
    session's code replaces the older session's;
  - the bot start's send counts against the address that opened the session;
  - a resend refused by the cooldown or a send limit no longer counts against
    `max-resends-per-session` (the cap stays in the database).
- `VerificationCodeService.createCode` and `verifyCode` no longer mark the caller's transaction
  rollback-only when they refuse (cooldown, send limit, wrong code, budget): a caller may catch the
  refusal. Callers that let it propagate roll back as before. The cooldown is thrown as
  `VerificationCodeService.CodeCooldownException`, an `IllegalStateException` (409, as before).
- Constructor changes: `VerificationCodeService` (`TelegramAuthProperties`), `TelegramAuthService`
  (`VerificationCodeService` instead of `PasswordEncoder`; optional `TelegramAuthMessages` and
  `TelegramBotConversation` at the end), `TelegramWebhookController` (`TelegramBotConversation`
  instead of `TelegramAuthService`).
- `TelegramVerifyResponse.error` is the enum `TelegramVerifyError` (with the `HttpStatus` it answers)
  instead of a `String`. The JSON is unchanged — the enum is written by name. Kotlin/Java code that
  compares `error` with a string compares with the constant instead.
- Code sends go through `CodeDispatcher`. `SmtpEmailService` sends at once instead of deferring to
  after commit itself; a consumer that calls an `EmailService` directly inside a transaction should
  call `CodeDispatcher` instead. Constructor changes: `AccountManagementService`, `LocalAuthService`,
  `EmailOtpService`, `PhoneOtpService` (`CodeDispatcher` instead of `EmailService` /
  `OtpDeliveryService` and `AfterCommitRunner`), `SmtpEmailService` (no `AfterCommitRunner`),
  `LocalAuthController` (`PasswordRecoveryService`), `AccountManagementController`
  (`ReauthenticationService`). `ReauthProof` moved to `ReauthenticationService.kt`, same package.
- Admin user creation lives in `AdminUserService.createUser`, which checks the recent login once
  instead of twice; `RoleService.requireKnown`, the 409 for a taken email and `UserRegisteredEvent`
  (`byAdmin = true`) are unchanged. Constructor changes: `UserService` (`UserRepository`,
  `UserProvisioningService`, `AdminUserService`), `AdminUserService` (no `UserService`),
  `LocalAuthService`, `GoogleOAuth2Service`, `AppleOAuth2Service`, `PhoneOtpService`,
  `EmailOtpService` (`UserProvisioningService` instead of `UserService`). `TelegramAuthService` and
  `TelegramBotConversation` still take `UserService`.
- `VerificationCodeService` and `TelegramAuthController` take the client address from
  `ClientAddressResolver` instead of reading the request themselves; with the default resolver the
  limits key on the same addresses as before. Constructor changes: `VerificationCodeService`
  (`ClientAddressResolver` at the end), `TelegramAuthController` (`ClientAddressResolver` before
  `TelegramAuthProperties`).
- The traits of a verification purpose live on its `VerificationPurpose` entry: `identifierKind`
  (`IdentifierKind.EMAIL` / `PHONE` / `USER_ID` — email identifiers are compared without case),
  `shortLived`, `codeSettings` (which `app.auth.*` group gives the code length, dev code and limits)
  and `phoneFrom(record)`. `VerificationCodeService` and `TelegramGatewayReportService` no longer
  list purposes in `when` chains, so a new purpose is one enum entry. Codes, lifetimes, attempt
  limits and dev codes of the existing purposes are unchanged.
- `NotificationController` is split into `DeviceTokenController` (device tokens and topic
  subscriptions), `PushSendController` (sending and history) and
  `NotificationPreferenceController`; URLs, JSON and the admin rules are unchanged. The class
  `NotificationController` is gone. `PushSendController` keeps the bean name
  `notificationController`, so a reference to that name still finds the send endpoints; the other
  two are the new beans `deviceTokenController` and `notificationPreferenceController`.
  `NotificationPreferenceResponse.from(map)` builds the preferences answer; the default for a
  channel without a row lives only in `NotificationPreferenceService`.
- The mail-send quota and attachment caps (`MailSendPolicy`, `app.mail.limits.*`) are applied by
  the tracked mail service (`TrackedMailService.sendEmail`, i.e. `SmtpMailService` and
  `ExternalMailService`) and by the built-in `ConsoleMailService` (now built with the
  `MailSendPolicy` bean), not by `MailController`: a call to `MailService.sendEmail` that does not
  come through HTTP is held to them too. The HTTP answers are unchanged (409 over the quota, 400
  over an attachment cap), and attachments the service cannot carry are still refused with 400
  before the quota is looked at, without being charged to it. A consumer's own `MailService`
  enforces these limits itself, if it wants them — `MailSendPolicy` is a bean it can call. Signature
  and constructor changes: `MailSendPolicy.validateAttachments(attachments: List<EmailAttachment>)`
  (was `List<MultipartFile>`; the controller converts the files), `SmtpMailService` /
  `ExternalMailService` (`MailSendPolicy` before `verificationEmailMessages`), `MailController`
  (`MailService, MailboxReader, MailHistoryService` — no `MailSendPolicy`, `MailboxReader` instead
  of `ImapService`).
- Dependencies: Kotlin 2.4.21 → 2.5.0, libphonenumber 9.0.43 → 9.0.45, Twilio SDK 13.2.0 → 13.3.0,
  google-api-client 2.9.2 → 2.9.4; Maven wrapper 3.9.9 → 3.10.3. CI actions: `actions/checkout` v7,
  `actions/setup-java` v5, `actions/upload-artifact` v6, `osv-scanner-action` v2.7.1. A consumer
  compiling against the starters with Kotlin 2.4 still reads their metadata; 2.5 is recommended.

### Deprecated

- `TelegramAuthService.handleWebhookStart` / `handleWebhookContact` / `handleWebhookText` /
  `handleWebhookDefault` / `handleWebhookHelp`: delegate to `TelegramBotConversation`; call it
  instead. To be removed in the next release.
- `UserService.register`, `findOrCreateGoogleUser`, `linkGoogleAccount`, `findOrCreateAppleUser`,
  `findOrCreatePhoneUser`, `findOrCreateEmailOtpUser`, `findOrCreateTelegramUser`,
  `telegramUserHasPhone`: delegate to `UserProvisioningService`. `UserService.createUserByAdmin`:
  delegates to `AdminUserService` and still writes no audit record; call
  `AdminUserService.createUser(adminId, …)` instead. To be removed in the next minor release.

## 0.2.1 — 2026-12-17

Release-only changes: the code and the API of both starters are the same as in 0.2.0.
**Consumers change nothing** — the coordinates stay `kz.innlab:auth-spring-boot-starter` and
`kz.innlab:notification-spring-boot-starter`, only the version moves.

### Changed

- **Only the two starters are published.** The parent pom `kz.innlab:auth-spring-boot-starter-parent`
  is no longer deployed to Central (0.2.0 and earlier keep theirs). The starters publish poms
  flattened by `flatten-maven-plugin`: no `<parent>`, every dependency with an explicit version
  (Spring Boot's BOM and the former parent's `dependencyManagement` resolved), scope and `optional`
  kept, `notification-spring-boot-starter` depending on the core at its exact version.
- **The Central bundle check** (`scripts/ci/check-staged-bundle.sh`) expects exactly the core and
  notification, and fails on a pom with `<parent>` or a dependency without `<version>`.
- **Flux release pipeline** (`.flux-ci.yml`): no `spec:inputs` (the Run pipeline form does not
  show them); `deploy` starts by itself once `check` and `stage` are green — no Play, no confirmation; the
  deployment still stops at VALIDATED and Publish on Central stays manual; the pipeline name no
  longer shows `0.0.0`; the Surefire reports artifact (`*/target/surefire-reports/**`) now finds the
  files.
- **Release without a version-bump PR.** The version is written once, in the `revision` property of
  the parent pom (CI-friendly `${revision}` in every module; the installed parent and `demo-app`
  poms get it resolved by `flatten-maven-plugin`). `master` holds the next release as
  `X.Y.Z-SNAPSHOT`; Run pipeline takes no variables: `check` releases the pom version without
  `-SNAPSHOT`, fails if it is already on Maven Central, if `CHANGELOG.md` has no `## X.Y.Z` or if a
  `RELEASE_VERSION` passed anyway differs, and hands the version to `stage` and `deploy` (dotenv),
  which build with `-Drevision=X.Y.Z`. The bundle check also rejects poms with `${revision}` or
  `-SNAPSHOT`. After publishing: tag by hand, then a PR raising `revision` to the next `-SNAPSHOT`.

### Fixed

- **Consumers get guava and org.json without known vulnerabilities.** The fixed versions
  (guava 33.8.0-jre against GHSA-xxph-c9ww-hj94, org.json 20260814 against GHSA-ghc9-756g-vrcv) were
  pinned only in the parent's `dependencyManagement`, which a consumer's Maven never applies, so an
  application resolved guava 33.1.0-jre (via `google-api-client`, `firebase-admin`) and org.json
  20240303 (via `twilio`). Now the core declares both as direct compile dependencies and
  notification declares both too, so the published poms carry the fixed versions. An application whose
  own `dependencyManagement` (for example an imported `libraries-bom`) manages guava or org.json still
  decides the version itself.

## 0.2.0 — 2026-12-17

The starter is split into two artifacts: `kz.innlab:auth-spring-boot-starter` (authentication, user,
every Flyway migration) and `kz.innlab:notification-spring-boot-starter` (push, topics, preferences,
the mail API, IMAP, `mail_history`). The core no longer needs any notification bean. An application
that only uses authentication keeps one dependency; one that uses notification adds the second —
see **Upgrading from 0.1.x**.

### Upgrading from 0.1.x

1. **Push and mail moved to a second artifact.** Push notifications, topics, preferences,
   `/api/v1/notifications/**`, `/api/v1/mail/**`, the IMAP inbox and `mail_history` now come from
   `kz.innlab:notification-spring-boot-starter`. If you use any of them, add it next to the core
   (it depends on the core, so it alone is enough too):

   ```xml
   <dependency>
     <groupId>kz.innlab</groupId>
     <artifactId>notification-spring-boot-starter</artifactId>
     <version>0.2.0</version>
   </dependency>
   ```

   Without it these endpoints are not mapped and their beans (`NotificationService`,
   `DeviceTokenService`, `MailService`, `ImapService`, …) do not exist.
2. **`spring-boot-starter-mail` is optional in the core.** Without the notification module,
   one-time codes go out by email through the core's `SmtpEmailService` only with
   `app.mail.enabled=true` **and** `spring-boot-starter-mail` on the classpath — add it explicitly.
   Without it codes go to `ConsoleEmailService`, which logs that a code was sent (never the code),
   and a production profile refuses to start unless `allow-email` is waived.
3. **The notification tables stay in the `auth` schema.** `device_tokens`, `notification_history`,
   `notification_topics`, `notification_preferences` and `mail_history` are created by the core's
   migrations (V3, V4, V10, V14, V18), so they exist even without the notification module. That is
   expected: leave them in place, and do not expect a separate migration set for notification.
4. **Classes moved packages** — update imports if you reference them; bean names stay:
   - `ConsoleEmailService` → `kz.innlab.starter.authentication.service`;
   - `MailConfig`, `NotificationConfig`, `FirebaseConfig`, `DeviceTokenProperties` →
     `kz.innlab.starter.notification.config`;
   - `NotificationAutoConfiguration`, `NotificationProductionSafetyConfiguration` →
     `kz.innlab.starter.notification.autoconfigure`.
5. **`jsoup` and `firebase-admin` come with the notification module**, not the core. If your own
   code uses either and you only depend on the core, declare it yourself.
6. **Your own `EmailService` or `DeviceRegistrationRevoker` wins.** The notification beans that
   implement these ports (`deviceTokenService`, `smtpMailService`, `externalMailService`) are
   `@Fallback`; in 0.1.x your bean next to them failed startup with "two candidates".
7. **With your own `MailService` and `app.mail.enabled=true`, codes now go over SMTP**
   (`smtpEmailService`), not to the console as in 0.1.x.
8. **New extension point `AuthorizationRulesCustomizer`**: a bean of it adds URL rules to the
   starter's filter chain after the admin rules and before every `permitAll`.
9. **Properties and bean names are unchanged.** No `app.*` key was renamed, and every bean keeps
   its name.

### Added

- `NoOpDeviceRegistrationRevoker` (bean `noOpDeviceRegistrationRevoker`): the default
  `DeviceRegistrationRevoker` when no `DeviceTokenService` is present.
- `SmtpEmailService` (bean `smtpEmailService`): sends one-time-code emails over the
  `JavaMailSender`, after commit, with copy from `VerificationEmailMessages` and no `mail_history`.
  Active with `app.mail.enabled=true` when no other `EmailService` exists — notably when the
  application declares its own `MailService`, which switches `smtpMailService` off: codes used to
  fall back to the console there and now go out over SMTP.
- `CoreDefaultsAutoConfiguration`, a second auto-configuration ordered after
  `AuthAutoConfiguration`, which declares the defaults above together with `consoleEmailService`
  and `verificationEmailMessages`.
- `AuthorizationRulesCustomizer`: a bean of this type adds URL rules to the starter's filter chain.
  Customizers run after the core's admin rules and before every `permitAll`, including
  `app.auth.security.public-paths`, so a broad public path cannot open what they protect.
- `NotificationAuthorizationRules` (bean `notificationAuthorizationRules`): the admin-only rules for
  `/api/v1/notifications/send/topic`, `/api/v1/mail/inbox/**` and `/api/v1/mail/send/**`, moved
  out of `SecurityConfig`. Same paths, same order relative to the public paths.
- `NotificationProductionSafetyCheck` (bean `notificationProductionSafetyCheck`, production
  profiles only): the console `MailService` check moved out of `ProductionSafetyConfig`. Same keys
  (`app.security.console-fallbacks.allow-mail`, `app.security.allow-console-fallbacks`) and message.

### Changed

- **Notification is a separate artifact.** The build is now a multi-module Maven project, version
  `0.2.0`, with a parent pom (`kz.innlab:auth-spring-boot-starter-parent`) and:
  - `kz.innlab:auth-spring-boot-starter` — the core (authentication, user, shared, config, its
    auto-configuration and every Flyway migration). It no longer depends on `firebase-admin` or
    `jsoup`, and `spring-boot-starter-mail` is `optional`: without it codes go to
    `ConsoleEmailService`; add it to send them over SMTP (`SmtpEmailService`).
  - `kz.innlab:notification-spring-boot-starter` — the whole `kz.innlab.starter.notification`
    package with its own `AutoConfiguration.imports`; depends on the core and brings
    `firebase-admin`, `spring-boot-starter-mail` and `jsoup`.
  - `demo-app` — the runnable application and its `application*.yaml`; not published. Run it with
    `SPRING_PROFILES_ACTIVE=dev ./mvnw -pl demo-app -am spring-boot:run`.

  Packages, class names, bean names and properties are unchanged. An application that uses push
  notifications, topics, preferences or the mail API adds `notification-spring-boot-starter` next
  to (or instead of) `auth-spring-boot-starter`.
- `ConsoleEmailService` moved from `kz.innlab.starter.notification.service` to
  `kz.innlab.starter.authentication.service`; update the import if you reference the class. Bean
  names are unchanged.
- `SecurityConfig` and `ProductionSafetyConfig` no longer reference the notification module. A
  production start with console mail fallbacks now reports the mail problem in a separate failure
  from the core's problems (SMS, verification email, dev codes and the rest).
- Notification is a separate auto-configuration: `NotificationAutoConfiguration`
  (`kz.innlab.starter.notification.autoconfigure`) is listed in `AutoConfiguration.imports`,
  ordered after `AuthAutoConfiguration` and before `CoreDefaultsAutoConfiguration`.
  `AuthAutoConfiguration` no longer imports any notification configuration, and no class outside
  `kz.innlab.starter.notification` references that package. An application that excludes
  `NotificationAutoConfiguration` runs on the core alone: no notification beans, no
  `/api/v1/notifications` or `/api/v1/mail` endpoints, codes via `SmtpEmailService` /
  `ConsoleEmailService`.
- Moved to `kz.innlab.starter.notification.config`: `NotificationConfig`, `FirebaseConfig`,
  `MailConfig` (mail services only) and `DeviceTokenProperties`;
  `NotificationProductionSafetyConfiguration` moved to `kz.innlab.starter.notification.autoconfigure`.
  Update the import if you reference one of them. Bean names and property prefixes are unchanged.
- The `javaMailSender` bean (`app.mail.enabled=true`, no `JavaMailSender` of your own) moved from
  `MailConfig` to the core's `CoreDefaultsAutoConfiguration`, so a core-only application with mail
  enabled starts without declaring one. `MailProperties` (`app.mail.*`) stays in the core.

### Fixed

- A consumer's own `DeviceRegistrationRevoker` or `EmailService` bean no longer fails startup with
  two candidates next to `deviceTokenService` or, with mail enabled, `smtpMailService` /
  `externalMailService`. Those beans are now `@Fallback` for the core's ports: the consumer's bean
  is injected, and the notification services keep serving their own types.

## 0.1.9 — 2026-12-06

Dependency update to Spring Boot 4.2.0 and Kotlin 2.4, roles managed at runtime, push to Firebase Installation IDs, and
the Telegram Gateway as a phone OTP channel with a configurable channel order, signed delivery
reports and an optional fallback for undelivered codes.
Adds migrations `V18__device_token_target_type.sql`, `V19__verification_gateway_request.sql` and `V20__roles.sql`. No breaking changes for applications that
only configure the starter; see **Changed** if you call the notification classes or `Role` yourself.

### Added

- **Roles managed at runtime.** Roles live in the new `roles` table (`V20__roles.sql`), managed by
  admins through `GET/POST /api/v1/admin/roles`, `PATCH/DELETE /api/v1/admin/roles/{name}` or in
  code through `RoleService`. `USER` and `ADMIN` always exist and cannot be deleted; a role a user
  still holds cannot be deleted either (409, and a foreign key from `user_roles.role` enforces it
  in the database). Assigning a role that does not exist answers 400. Roles travel in the access
  token as `ROLE_<name>`, so `hasRole('MANAGER')` works; the starter grants custom roles nothing
  else. The migration creates a row for every role already found in `user_roles`. Creating and
  deleting roles is recorded in `admin_audit_log`.
- **Push to Firebase Installation IDs (FIDs).** firebase-admin 9.12 deprecates addressing a device
  by its FCM registration token in favour of its FID. The two are different values, so
  `POST /api/v1/notifications/tokens` takes an optional `tokenType`: `TOKEN` (default, as
  before) or `FID`. The registration stores it (`device_tokens.target_type`), sends route each
  device by its type, and `DeviceTokenResponse` returns it. Topic subscription stays
  token-only, as FCM has no FID variant; subscribing an FID answers 400.
- `PushService.sendToFid` and `PushService.sendMulticastToTargets`, both with default
  implementations, so an existing custom `PushService` keeps compiling. It is only called for
  FIDs, and its defaults refuse them; override both to deliver to FIDs. Token-only multicasts
  still go through `sendMulticast`.
- **Telegram Gateway as a phone OTP channel.** `TelegramGatewayService` sends the starter's own
  code through `POST https://gatewayapi.telegram.org/sendVerificationMessage` (Bearer token,
  `phone_number`, `code`, `ttl`, optional `sender_username` / `callback_url`); `ok=false`, an HTTP
  error or a timeout throws `TelegramGatewayException`. Settings under
  `app.auth.telegram-gateway.*` (`TelegramGatewayProperties`, validated: `ttl-seconds` 30–300, the
  phone code lifetime). Off by default. `ProductionSafetyConfig` refuses to start under a
  production profile when it is enabled without a token.
- **Telegram Gateway delivery reports.** `POST /api/v1/auth/telegram-gateway/callback`
  (`TelegramGatewayCallbackController`, registered with the gateway) receives the `RequestStatus`
  the Gateway posts to `callback-url`. Public, no JWT, exempt from CSRF; instead the
  `X-Request-Signature` HMAC (key `SHA256(token)`, data `X-Request-Timestamp` + `\n` + raw body)
  is checked over the raw request bytes in constant time. A missing header, a wrong signature or a
  timestamp outside `app.auth.telegram-gateway.callback-max-age` (default 5 min) answers 401; with
  no token configured, 403 for everything. A validly signed report always gets 200, also for an
  unknown `request_id`. Reports are logged with the phone masked, without the code or
  `code_entered`. The `request_id` of each send is stored on the verification
  (`verification_codes.gateway_request_id`, migration V19).
- **Fallback for undelivered Telegram codes.** `app.auth.telegram-gateway.fallback-on-undelivered`
  (default `false`): on `delivery_status.status = expired`, if the verification is not used,
  expired or out of attempts, `VerificationCodeService.reissueCode` replaces its code — same
  `verificationId`, expiry and attempt count, the old code stops working — and the new one goes,
  after commit, through the channels after `telegram` in `app.auth.otp.delivery-order`. Counts
  against the per-purpose send limit. The new code lives only what is left of the old one, so the
  setting needs `ttl-seconds` below the 300 s phone code lifetime: otherwise startup fails.
- `ProductionSafetyConfig` refuses to start under a production profile when the gateway is
  enabled with a `callback-url` that is not `https://`.
- `OtpDeliveryChannel.sendCode(phone, code, verificationId)` (default: the two-argument form) and
  `OtpDeliveryService.sendCode(phone, code, verificationId)` / `sendCodeAfter` / `channelsAfter`.
  The starter's phone flows now pass the verification id; a test double of `OtpDeliveryChannel`
  that stubs only the two-argument method sees the three-argument call there.
- **Configurable OTP channel order.** `app.auth.otp.delivery-order` (default `[whatsapp, sms]` —
  unchanged behaviour) lists the channels `telegram`, `whatsapp`, `sms` in the order they are
  tried; a failing channel hands over to the next. When the last one fails too, the caller gets
  `OtpDeliveryException` (500), which names the channels and exception classes but not the
  provider's message — that text can carry the code and the full number.
  A listed channel without a bean is skipped; an order with no available channel fails at
  startup. New `OtpDeliveryChannel` interface: every bean of it is a channel under its `name`,
  one named `sms` / `whatsapp` replaces the built-in channel.

### Changed

- **`Role` is a class, not an enum.** An enum compiled into the starter could not be extended.
  `Role.USER`, `Role.ADMIN`, `role.name` and `Role.ADMIN in user.roles` compile as before; use
  `Role.of("MANAGER")` instead of `Role.valueOf`, and `Role.BUILT_IN` instead of `Role.entries`.
  `when` over a `Role` needs an `else` branch. JSON and the database keep the role's name.
- `UserRepository.countAdmins()` / `lockAdmins()` are now `countWithRole(role)` /
  `lockWithRole(role)`. `UserService` and `AdminUserService` constructors take a `RoleService`
  as their last argument.
- When every phone OTP channel fails, `OtpDeliveryService` throws `OtpDeliveryException` instead
  of the SMS provider's own exception, so the provider's text (code, full number) reaches neither
  the log nor the response. An `IllegalStateException` from an SMS provider used to answer 409;
  it now answers 500, like any other delivery failure.
- `OtpDeliveryService`'s constructor takes the channel beans and `OtpDeliveryProperties`
  besides `Optional<WhatsAppService>` and `SmsService`; only code that constructs it by hand is
  affected.
- `NotificationDispatcher.dispatchToToken` / `dispatchMulticast` take `PushTarget` instead of
  `String`, and `DeviceToken` / `DeviceTokenService.register` take an optional
  `PushTargetType` (default `TOKEN`).

### Dev environment

- `application-dev.yaml` now defaults the database login to `template` / `template`, matching
  `docker-compose.yml`; `docker compose up -d` followed by `SPRING_PROFILES_ACTIVE=dev ./mvnw spring-boot:run`
  no longer fails with `password authentication failed`.
- The compose healthcheck uses the container's `POSTGRES_USER`/`POSTGRES_DB` instead of a hard-coded
  `template`, so it passes with an overridden `DB_USERNAME`.
- README, `CLAUDE.md` and `INSTALL_INSTRUCTION.md`: Spring does not read `.env` (export it with
  `set -a; source .env; set +a`), and a `postgres_data` volume made with other credentials needs
  `docker compose down -v`. `application-prod.yaml` still has no defaults.

### Dependencies

- Spring Boot 4.1.1 → 4.2.0 (Spring Framework 7.1.0, Spring Security 7.2.0, Hibernate
  7.4.15, Jackson 3.1.8, Flyway 12.11.0). Boot now manages Tomcat 11.0.27 and Jackson 3.1.7 / 2.21.7, so the
  `tomcat.version`, `jackson-bom.version` and `jackson-2-bom.version` overrides are gone.
- Kotlin 2.3.21 → 2.4.21; the `-Xannotation-default-target=param-property` flag is dropped, as
  it is the default from 2.4.
- firebase-admin 9.4.3 → 9.12.0, google-api-client 2.9.0 → 2.9.2, libraries-bom 26.88.1 →
  26.93.0, springdoc-openapi 3.0.2 → 3.2.1, twilio 11.3.3 → 13.2.0, libphonenumber 8.13.52 →
  9.0.43, jsoup 1.23.2 → 1.24.1, greenmail 2.1.3 → 2.1.15.
- Transitive guava 33.6.0 → 33.8.0-jre (GHSA-xxph-c9ww-hj94, via google-api-client) and org.json
  20240303 → 20260814 (GHSA-ghc9-756g-vrcv, via twilio) are pinned in `dependencyManagement`;
  opentelemetry-api 1.68.0 (GHSA-ccrj-gw8r-854m) now comes from Spring Boot 4.2.
- Release plugins: maven-source-plugin 3.4.0, maven-jar-plugin 3.5.1, maven-gpg-plugin 3.2.8,
  central-publishing-maven-plugin 0.12.0.

## 0.1.8 — 2026-10-23

Bug fix release: 0.1.7 and earlier never delivered one-time-code emails through the built-in
SMTP or external mail service. Also Google account linking and Telegram phone sharing. Adds
migration `V17__telegram_session_phone.sql`. No breaking changes for applications that only
configure the starter; see **Changed** if you construct its classes yourself.

### Added

- **Telegram login can require the user's phone number** (`app.auth.telegram.require-phone`, off by
  default). After `/start` the bot shows a `request_contact` button instead of the code; the code
  is sent once the user shares their own contact. A forwarded contact (its `user_id` is not the
  sender's) is refused. The number is stored on the user in E.164. A new Telegram account whose
  number belongs to an existing user is linked to that user; a number already linked to another
  Telegram account, or used by another account when an existing Telegram user adds it, answers
  409. Telegram users that already have a phone are not asked.
- `TelegramStatusResponse.phoneRequired` and the `phone_requested` status, so a frontend can tell
  the user to share their number in the bot.
- `TelegramBotService.requestContact` / `sendMessageRemovingKeyboard` and
  `TelegramBotMessages.phoneRequest` / `phoneButton` / `phoneRejected`. All have default
  implementations, so existing custom beans keep compiling; a custom `TelegramBotService` must
  override `requestContact` to show the button.
- `VerificationEmailMessages`: subject, plain text and HTML of one-time-code emails. Declare a
  bean of this type to translate or rebrand them.
- `app.mail.external.connect-timeout` (default 5 s) and `app.mail.external.read-timeout`
  (default 30 s, was a fixed 15 s).
- **Linking Google to an existing account.** `POST /api/v1/users/me/providers/google` with
  `{ "idToken": … }` links a Google account to the signed-in user when Google has verified its
  email and the email equals the user's (case-insensitive); a different email answers 403, a
  Google account linked to another user or a second Google account 409. A matching link also
  marks the user's email verified. The 409 on Google sign-in said "sign in to link a provider",
  but there was no way to do so, so invite-only applications (`registration.enabled=false`) could
  not let anyone in through Google.
- `app.auth.google.link-by-verified-email` (off by default): Google sign-in links an existing
  account with the same Google-verified email instead of answering 409. It does not apply to an
  account whose email is unverified, to an admin, or to an account with another Google account
  linked.

### Fixed

- **Code emails were never sent by the starter's own mail services.** `EmailOtpService` and
  `LocalAuthService` defer `sendCode` until after commit, and `SmtpMailService` /
  `ExternalMailService` deferred the send a second time. Spring runs `afterCommit` over a snapshot
  of the registered synchronizations, so the second registration never ran: the request answered
  200, the code was stored, and no email left — with no log line, even at DEBUG. The dev profile's
  `ConsoleEmailService` and the test suite's mocked `EmailService` both hid it.
  `AfterCommitRunner` now runs an action at once when it is called from an action it is already
  running after commit.
- **Code emails showed the internal purpose name** ("EMAIL_LOGIN Verification Code"). The default
  copy is now readable English with an HTML version.
- **`ExternalMailService` reported mail that was sent as failed** when the service answered after
  the read timeout. A late answer is now logged as a warning ("the email may have been sent"),
  `send` throws `MailOutcomeUnknownException`, and `sendEmail` leaves the history row `PENDING`
  instead of `FAILED`.
- Successful sends through `ExternalMailService`, and code emails over SMTP, are logged at INFO
  with a masked address; before, success was visible only at DEBUG.

### Changed

- Code email copy: subjects such as "Your sign-in code" replace "EMAIL_LOGIN Verification Code",
  and SMTP code emails are multipart (text + HTML).
- The external mail service read timeout defaults to 30 s (was a fixed 15 s).
- For code that constructs or calls starter classes directly (Kotlin source compatible, not binary
  compatible — recompile): `ExternalMailService`, `SmtpMailService` and `GoogleOAuth2Service` take
  one more constructor argument with a default, and `UserService.findOrCreateGoogleUser` takes a
  `linkByVerifiedEmail` argument with a default. `ExternalMailService.send` can throw
  `MailOutcomeUnknownException` when the service answers too late.

## 0.1.7 — 2026-10-06

Bug fix release. No breaking changes, no migrations.

### Fixed

- **The `XSRF-TOKEN` cookie was cleared on every cookie-authenticated request.** The filter chain
  is stateless, so Spring treated each request carrying the access cookie as a new login, and the
  default `CsrfAuthenticationStrategy` cleared the token in the response — GET requests included.
  A frontend could not cache the token and needed an extra `GET /api/v1/auth/csrf` before each
  write. The CSRF configuration now uses `NullAuthenticatedSessionStrategy`; fetch the token once
  and reuse it. CSRF enforcement on writes is unchanged.
- The JWT audience validator no longer uses an unnecessary safe call, which caused a Kotlin
  compiler warning.

### Changed

- Release signing (`maven-gpg-plugin`) runs with `bestPractices`: the GPG passphrase must come from
  `MAVEN_GPG_PASSPHRASE` or `gpg-agent`, not from `settings.xml`. Affects only maintainers who
  publish the starter.
- Tests use Jackson 3 `JsonNode.asString()` instead of the deprecated `asText()`.

## 0.1.6 — 2026-10-05

Security release. **0.1.5 and earlier do not enforce CSRF on requests authenticated by the
`access_token` cookie**, and enforce the admin recent-login rule only in the starter's own
controller, so consumer endpoints calling the admin services skip it. Both fixed. Breaking changes
below; no migrations.

### Security

- **CSRF was not enforced on cookie-authenticated requests.** In cookie mode the access cookie was
  read by a `BearerTokenResolver` plugged into the resource server, and the resource server exempts
  from CSRF every request its resolver finds a token in. Any state-changing request carrying only
  the access cookie skipped CSRF — a forged write to a consumer's own endpoint answered `204`. The
  cookie is now turned into an `Authorization` header by `AccessTokenCookieFilter` **after**
  `CsrfFilter`, so CSRF judges the request as the browser sent it. Requests with their own
  `Authorization` header still need no CSRF token.
- **The recent-login rule for admin actions is enforced in the services**, not only in the
  starter's controller. A consumer endpoint calling `AdminUserService` (or
  `UserService.createUserByAdmin`) directly — a team screen, an invitation flow — skipped it.
  The check lives in the new public `FreshLoginGuard` bean; call `requireFreshLogin()` from your
  own endpoints that grant access in the same way. A JWT caller must have logged in within
  `app.auth.security.admin-fresh-login-seconds`; an anonymous caller is refused; code running with
  no authentication at all (a scheduled job, a migration) is allowed.
- `ForbiddenOperationException` carries `@ResponseStatus(FORBIDDEN)`, so it answers `403` from
  consumer controllers too (the starter's exception handler only covers its own).

### Changed (breaking)

- `AdminUserService` and `UserService` take a `FreshLoginGuard` constructor argument, and their
  account-handover methods throw `RecentLoginRequiredException` (403) for a stale or anonymous
  caller. Calls with no authentication in the security context are unaffected.
- `CookieBearerTokenResolver` is deprecated and no longer used. Plugged into a resource server, it
  disables CSRF for cookie-authenticated requests.

## 0.1.5 — 2026-10-02

Second security release, from a re-audit of 0.1.4. **0.1.4 and earlier ship
`application-dev.yaml` inside the jar** (fixed `123456` login codes for any application running
with the `dev` profile and no file of its own) — upgrade. Also fixes SMS toll fraud, a rate
limiter that could be filled to lock everyone out, admin endpoints that relied on URL rules alone,
gaps in the email-OTP takeover fix, and a set of smaller issues. Contains **breaking changes** (listed below) and
migration `V16`.

### Security

- **The starter jar no longer ships `application*.yaml`.** They configure this repository's
  runnable app, but packaged they loaded into every consumer without a file of the same name. A
  consumer running with the `dev` profile and no `application-dev.yaml` of its own got every
  `dev-code` override, so anyone could log in with `123456`. **This affects 0.1.4 and earlier:**
  upgrade, or ship your own `application-dev.yaml`. CI now fails if the files reappear.
- **Email code identifiers ignore letter case.** Reset, verify and resend keyed codes on the raw
  input, so every case variant of an address had its own code and guessing budget — unlimited
  guessing, and a way around the email-OTP takeover fix.
- **An unverified account cannot change its email or phone**, and when email-code login claims an
  unverified account it also clears the phone and drops push devices (new
  `DeviceRegistrationRevoker` port). Completing an email change marks the address verified.
- **Admin-only handlers are enforced with `@PreAuthorize`**, not only by URL rules, so they stay
  closed when `app.auth.security.enabled=false` or the consumer defines its own chain.
  `AccessDeniedException` answers `403`. The starter's `jwtDecoder` is `@Primary`, which also fixes
  startup with the starter's chain disabled (two `JwtDecoder` candidates).
- **Account-handover admin actions need a recent login**: password, email, phone and role changes,
  deletion and creation of a user require the token's `auth_time` within
  `app.auth.security.admin-fresh-login-seconds` (default 900). An admin email change ends the
  target's sessions.
- **Last-admin check counts admins in a separate statement after locking them**; on PostgreSQL the
  locking query's own result still counted an admin demoted by a concurrent transaction.
- **Actuator endpoints other than health are admin-only.**
- **Per-client code-send limit buckets IPv6 by /64**, so rotating addresses inside one subscriber's
  prefix no longer escapes it.
- **Input bounds**: push `data` keys/values (64/1024 characters), topic broadcast body and data,
  `fcmToken` (512) and `deviceId` (255) at registration, mail subject (255). Each used to be
  unbounded or wider than its column, answering `500` or storing megabytes per call.
- **Mail**: recipient addresses are masked in every mail log; `ExternalMailService.sendCode` sends
  after commit with connect/read timeouts instead of synchronously inside the caller's transaction;
  inbox HTML also drops `<img>` (tracking pixels).
- **Errors**: malformed path variables and missing parameters answer `400`, concurrent-update and
  unique-constraint conflicts `409` (all were `500`). `IllegalStateException`/`IllegalArgumentException`
  messages reach the client only when the starter threw them, not a library.
- **Key material**: `generate-keystore.sh` writes to `secrets/` with a generated password and refuses
  paths under `src/`; the jar excludes `*.p12`, `*.jks`, `*.pem`, `*.key`. `publish.sh` no longer
  puts the GitHub token on the command line.
- **`V16` gives `refresh_tokens.authenticated_at` a default** (`1970-01-01`, metadata-only), so
  instances still on an older version keep creating refresh tokens during a rolling deploy; those
  tokens count as "logged in at the epoch". `V15` itself is unchanged — it shipped in 0.1.4.
- **The in-memory rate limiter no longer locks newcomers out when full.** At capacity it refused
  every key it was not already tracking, so filling it with fresh emails answered `429` to every
  other user. It now evicts expired entries, then the lowest-count ones; a flood of fresh keys
  mostly evicts itself, and a key with accumulated failures survives it.
- **Code sending is limited per client and per purpose.** The per-identifier cooldown let one
  client send codes to an unbounded list of phone numbers (SMS toll fraud). New limits:
  `app.auth.rate-limit.code-send-per-client` (default 20 per hour per client address) and
  `app.auth.rate-limit.code-send-per-purpose` (default 1,000 per hour, a circuit breaker), both
  answered with `429` and `Retry-After`. **Behind a reverse proxy, set
  `server.forward-headers-strategy`**, or every request shares the proxy's address and the
  per-client limit acts as a global one.
- **The console Telegram bot no longer logs message text**, which carried the login code.
  `ProductionSafetyConfig` refuses to start with Telegram enabled and no bot token.
- **The Telegram webhook secret is compared in constant time.**
- **Admin user list**: sorting is limited to `email`, `name`, `phone`, `createdAt` (sorting by
  `passwordHash` was accepted) and pages are capped at 100 rows (Spring's default ceiling is 2000).
- **Last-admin race**: removing the admin role or deleting an admin locks the admin rows before
  counting, so two admins demoting each other at once can no longer leave none.
- **Admin user creation is audited** (`CREATE_USER`), through the new `AdminUserService.createUser`.
- **Admin profile updates are validated**: `name` up to 255 characters, `picture` an http(s) URL.
- **Shared inbox HTML is sanitized** with jsoup (`Safelist.relaxed()`) before it is returned:
  scripts, event handlers and `javascript:` links from outside senders are stripped. The inbox
  listing fetches only the requested page, rejects a negative offset, and IMAP calls time out
  after 10 seconds.
- **Email lookups ignore letter case everywhere** — login, password reset, verification, email
  changes and admin checks. Mixed-case input used to fail login and answer 500 on duplicates.
- **Push payloads are bounded**: `body` up to 2,000 characters, `data` up to 20 entries.
- **Less personal data in logs**: the admin audit log line no longer carries before/after values
  (they stay in the audit table); the console push and mail fallbacks no longer log device tokens,
  message content or full addresses.
- **`ProductionSafetyConfig` refuses auth cookies without `Secure`.**
- **The unused OAuth2 authorization server is gone**: the starter depends on
  `spring-boot-starter-oauth2-resource-server` instead, so consumers no longer get authorization
  server auto-configuration and its endpoints.
- `docker-compose.yml` binds PostgreSQL to `127.0.0.1`; CI runs with read-only `contents` permission.

### Changed (breaking)

- `spring-boot-starter-oauth2-authorization-server` is no longer a transitive dependency. A consumer
  that references `OAuth2AuthorizationServerAutoConfiguration` (for example to exclude it) must
  drop that reference, or add the dependency itself if it really runs an authorization server.
- The admin user list answers `400` for sort properties outside the allowlist.
- New dependency: `org.jsoup:jsoup`.
- `application*.yaml` are no longer in the jar. Settings you relied on from them (for example
  `app.auth.email-verification.enabled: true`, `spring.threads.virtual.enabled`, springdoc paths)
  now fall back to the code defaults unless your application sets them.
- Accounts with an unverified email get `403` on `change-email` / `change-phone` until they verify.
- Admin password, email, phone, role, delete and create calls answer `403` when the admin's login is
  older than 15 minutes; clients must send the admin through login again.
- Signed-in non-admins get `403` on `/actuator/**` other than health.

## 0.1.4 — 2026-10-02

Security release. It closes an account takeover through email-OTP login, an open mail relay and
several smaller holes found in a security review, and updates Jackson for seven advisories. It
contains **breaking changes** (listed below) and two migrations, `V14` and `V15`.

### Dependencies

- Jackson 3.1.7 and 2.21.7, overriding the 3.1.5 / 2.21.5 that Spring Boot 4.1.1 manages:
  GHSA-7hhh-6rmp-j9qf, GHSA-cxp5-3px4-pw24, GHSA-gx83-3vf8-gh7j, GHSA-p6pp-m3f8-5c89,
  GHSA-q4xh-88c3-wmh7, GHSA-wjgm-6hv5-3cvf, GHSA-wv8q-qhhj-9h54.

### Security

- **Account takeover through email-OTP login.** Anyone could register a victim's address with
  their own password; when the owner later signed in with an email code, that account was adopted
  with the registrant's password and refresh tokens intact. Email-OTP login now clears the password
  and revokes all refresh tokens of an account whose address was never verified.
- **Mail send is admin-only.** `POST /api/v1/mail/send` and `/send/with-attachments` were open to
  every authenticated user — a phishing relay from the application's domain that the per-user
  quota could not stop across accounts. They now require `ROLE_ADMIN`, like the inbox.
  `to` must be a single valid address; subject and bodies are size-limited.

- **Production guards cover more than the literal `prod` profile.** `ProductionSafetyConfig` and the
  JWT keystore check now run under any profile in `app.security.production-profiles`
  (default `prod,production`). A deployment running as `production` used to start with an
  in-memory signing key, accepted dev OTP overrides, and skipped every other check.
- **Swagger UI and the OpenAPI spec are no longer public.** Set
  `app.auth.security.public-api-docs=true` to serve them without authentication (the dev profile does).
- **Admin rules are evaluated before `public-paths`**, so an entry such as `/api/**` can no longer
  open `/api/v1/admin/**`, the shared inbox, topic broadcast or mail send.
- **The starter's exception handler is scoped to its own controllers.** It used to answer for the
  whole application and return the message of any `IllegalStateException`/`IllegalArgumentException`
  the consumer's code threw.
- **An FCM token belongs to one user.** Registering a token another user holds removes their
  registration, so the previous owner of a device can no longer push to whoever signs in on it next.
  Migration `V14` keeps the most recent registration of each duplicated token and adds a unique index.
- **One-time codes have a guessing budget across codes.** Each code allowed 3 attempts, but a new
  code (one a minute) started a fresh count, so an attacker could keep guessing indefinitely —
  about 28 hours on average to hit a 4-digit phone code. Code checks are now limited per identifier
  and purpose across codes: `app.auth.rate-limit.otp-verify` (default 10 per 24 hours), answered
  with `429` and `Retry-After`; a correct code clears the count. Anyone who knows an address can
  spend that budget, which blocks code login for that address for the window — lower the window if
  that trade-off does not suit you.
- **Changing email or phone requires proof of ownership.** A stolen access token was enough to
  move an account to the thief's address and then take it over through password reset or code
  login. `/users/me/change-email/request` and `/change-phone/request` now take `currentPassword`,
  or `reauthVerificationId` + `reauthCode` from the new `POST /users/me/reauth/request` (a code
  sent to the current email, or phone if there is no email). An account with no password, email or
  phone (Telegram-only) can add one only within 5 minutes of logging in. Completing either change
  revokes all refresh tokens.
- **Access tokens carry `auth_time`**, the time of the login they descend from. Refresh keeps it:
  migration `V15` adds `refresh_tokens.authenticated_at`, copied on every rotation.
- **Password reset, verification resend and email verification no longer reveal which addresses
  have accounts.** `forgot-password` and `verify-email/resend` answered `{"verificationId": null}`
  for unknown addresses and a UUID for real ones, took longer for real ones (synchronous mail
  send), and only real ones hit the once-a-minute cooldown. They now return a verificationId either
  way (a random one when nothing is sent), apply the cooldown to every address, hash a throwaway
  code when there is nothing to send, and send mail on the starter's executor. `verify-email` used
  to answer `200` for any already-verified address without checking the code.
- **Changing a user's roles revokes their refresh tokens**, so a demoted admin cannot keep minting
  tokens that carry the old roles.

### Changed (breaking)

- Password registrations start with `emailVerified = false` even when
  `app.auth.email-verification.enabled=false`. The account is not gated, but the profile no
  longer claims an address nobody proved. Users created before this release keep their value.
- `UserService` takes a `RefreshTokenRevoker` constructor argument. Applications that construct
  or subclass it must pass one.
- Login with a password for an account that has none now answers `401` instead of `500`.
- Swagger UI and `/v3/api-docs` require authentication unless `app.auth.security.public-api-docs=true`.
- Exceptions thrown by the consumer's own controllers are no longer turned into the starter's
  `ErrorResponse`; declare your own `@RestControllerAdvice` if you relied on it.
- Migration `V14` deletes all but the most recent registration of each duplicated FCM token.
- `/users/me/change-email/request` and `/change-phone/request` answer `403` without `currentPassword`
  or a re-authentication code. Clients must collect one before starting the change.
- `RefreshTokenService.rotate` returns `RotatedRefreshToken` instead of `Pair<User, String>`. It still
  destructures as `(user, rawToken)`.
- `AccountManagementService.requestEmailChange`/`requestPhoneChange` take a `ReauthProof`.
- Re-authentication codes reach `EmailService.sendCode` with purpose `"REAUTH"`; custom
  implementations that pick a template by purpose need one for it.
- `forgot-password` and `verify-email/resend` always return a `verificationId`; clients can no
  longer use `null` to say "no such account". `AccountManagementService.requestPasswordReset` and
  `resendEmailVerification` return `UUID` instead of `UUID?`.
- `verify-email` is no longer idempotent: repeating it after success answers `401`, as a spent code.
- Reset and resend codes are sent asynchronously on `authStarterTaskExecutor`; a failure to send
  no longer fails the request.

### Fixed

- The "maximum device tokens" error printed the properties object instead of the limit.

## 0.1.2

### Changed

- Upgraded to Spring Boot 4.1.1, Java 25 and Kotlin 2.3.21.
- Phone and email OTP lengths are independently configurable as 4 or 6 digits through
  `app.auth.phone.code-length` and `app.auth.email-otp.code-length`.

### Added

- Passwordless email OTP authentication through `POST /api/v1/auth/email/request` and
  `POST /api/v1/auth/email/verify`.
- Email OTP provider toggle: `app.auth.email-otp.enabled`.

## 0.1.1

Fixes a regression introduced in 0.1.0. No other changes — everything in the 0.1.0 notes below
still applies.

### Fixed

- **Cookie authentication did nothing in 0.1.0.** `AuthCookieWriter` was left out when the
  auto-configuration stopped scanning the starter package, and no `@Bean` method declared it.
  Every consumer of that bean injects it as `ObjectProvider<AuthCookieWriter>` and reads absence
  as "cookie mode off", so nothing failed: the application started clean, logged nothing, answered
  `200` — and never sent `Set-Cookie`. `app.auth.cookie.enabled=true` had no effect through yaml,
  environment variables or `SPRING_APPLICATION_JSON`.
- `FirebaseConfig.firebaseApp` gained `@ConditionalOnMissingBean(FirebaseApp::class)`, so a
  consumer that builds its own `FirebaseApp` no longer collides with the starter's.

### Changed

- **`ProductionSafetyConfig`'s console-fallback checks are waived per channel.** An application
  with no SMS provider could only get past the SMS check with
  `app.security.allow-console-fallbacks=true`, which disarmed the email and outgoing-mail guards
  along with it — the blanket switch bought a start-up at the cost of the guards that were still
  doing their job. Three new switches replace it for that purpose:

  | Property | Waives |
  |---|---|
  | `app.security.console-fallbacks.allow-sms` | phone OTP and `change-phone` codes |
  | `app.security.console-fallbacks.allow-email` | registration, password-reset and email-change codes |
  | `app.security.console-fallbacks.allow-mail` | outgoing mail from `/api/v1/mail` |

  `app.security.allow-console-fallbacks=true` still waives all three and keeps working; nothing
  needs to change on upgrade. The guard's messages now name the affected flows and the exact
  switch to set.

  The checks are not tied to whether a provider is enabled, which would be the obvious move:
  `/users/me/change-phone/request` sends an OTP whether or not `app.auth.phone.enabled` is set,
  and any consumer can call `MailService` directly, so "provider disabled" does not mean "channel
  unused". Declaring the waiver is the operator's call.

### Tests

The starter's own suite could not have caught this, and stayed green (174 tests) against the
broken artifact: `@SpringBootTest` boots `AuthStarterApplication`, whose `@SpringBootApplication`
scan covers `kz.innlab.starter` and creates any bean the auto-configuration forgets. A consumer
application lives in another package and gets no such backfill.

New tests under `kz.innlab.consumer` build the context the way a consumer does — from
`AuthAutoConfiguration` alone, with no scan of the starter package:

- `AutoConfigurationContractTest` — bean names and types, rebuilt on `ApplicationContextRunner`.
- `ConditionalBeanContractTest` — every `@ConditionalOnProperty` bean asserted present with the
  flag on and absent with it off. A missing optional bean does not break startup, so this is the
  only kind of test that catches this class of regression.
- `AutoConfigurationCoverageTest` — audits every stereotype-annotated class in the starter against
  the beans a real consumer context holds. Run against the broken commit it reports exactly one
  missing class, `AuthCookieWriter`, which is also the evidence that nothing else was dropped.
- `ConsumerCookieAuthIntegrationTest` — logs in over MockMvc from a consumer application and
  asserts the `Set-Cookie` headers with `HttpOnly`, `Secure` and `SameSite`.

## 0.1.0

**⛔ Withdrawn — use 0.1.1.** Cookie authentication is dead in this release (see 0.1.1 above).
Maven Central is immutable, so the artifact stays published; do not depend on it.

Security, transaction and architecture hardening. **Upgrading requires action** — see below.

The minor bump (rather than `0.0.14`) signals the size of the change: five breaking changes and
a new auto-configuration contract. Everything in `0.0.x` should be treated as superseded.

### ⚠ Upgrade steps

1. **Set `SPRING_PROFILES_ACTIVE` explicitly.** There is no default profile any more. Previously
   it fell back to `dev`, which silently enabled the fixed verification code `123456` on every
   OTP flow — a deployment that forgot the variable accepted that code in production.
2. **Review your public paths.** The filter chain now ends in `authenticated`, not `permitAll`.
   Anything your application serves outside `/api/**` is protected unless you list it under
   `app.auth.security.public-paths`. `/actuator/health` stays public for container health checks.
3. **Check admin roles.** `POST /api/v1/notifications/send/topic` and `/api/v1/mail/inbox/**` now
   require `ROLE_ADMIN`.
4. **Adjust these signatures** if you call them directly:
   `AdminUserService.list()` returns `Page<UserSummaryResponse>`;
   `TopicService.subscribe/unsubscribe` take a `userId` first argument.
5. **Apply migrations V8, V9 and V10.** V9 merges `sms_verifications` into `verification_codes`
   and drops the old table; V10 adds optimistic-locking columns.

Bean names, configuration property names and response JSON are unchanged.

### Fixed — security

- **Fixed OTP reachable in production.** The active profile defaulted to `dev`, enabling the
  `123456` override on every code flow. No default profile now, plus `ProductionSafetyConfig`
  refuses to start under `prod` with a dev override, console fallbacks, or Telegram enabled
  without a webhook secret.
- **Verification codes written to logs.** The console SMS/email fallbacks logged the raw code and
  are selected automatically whenever a real provider is not configured.
- **Push and shared inbox open to any user.** Any authenticated user could push to any FCM token,
  broadcast to a topic's whole subscriber base, and read the shared organisation mailbox.
- **Brute-force protection never applied.** The attempt counter was incremented inside the
  caller's transaction and the failure path threw, rolling the increment back — every attempt
  started from zero on all channels.
- **Refresh-token reuse detection revoked nothing.** The family delete happened in the same
  transaction as the throw that followed it, so a replayed token left every session usable.
- **No rate limit on login.** The password check answered as fast as the server could. Login and
  change-password are now limited (`app.auth.rate-limit.*`) and answer 429 with `Retry-After`.
- **Telegram**: resend reset the attempt counter with no cooldown, the webhook secret check was
  skipped when the secret was unset, and per-IP limits trusted a client-supplied
  `X-Forwarded-For`.
- **Weak passwords accepted** on change-password and reset-password, bypassing the registration
  policy.
- Apple token failures echoed the underlying parser message to the caller.

### Fixed — correctness

- External calls (SMTP, FCM, Telegram, SMS) no longer run inside open transactions holding a
  pooled DB connection; `@Async` work is scheduled after commit and runs on a bounded executor.
- Missing or malformed request bodies return 400 instead of 500; missing records return 404
  instead of 500.
- Optimistic locking added — concurrent updates to a user silently lost changes.
- N+1 removed from the admin user list.
- Admin search escapes LIKE wildcards; `%` used to match every row.

### Changed — architecture

- Auto-configuration registers beans explicitly with `@ConditionalOnMissingBean` instead of
  scanning its package, so **any** starter bean can now be replaced by declaring your own of the
  same type. Bean names are unchanged and covered by a contract test.
- Phone OTP merged into the shared one-time-code service; the duplicate table and its divergent
  copy of the brute-force checks are gone.
- Settings moved from scattered `@Value` to validated `@ConfigurationProperties`.
- Raw `Map` request/response bodies replaced by typed DTOs, restoring `@Valid` and the OpenAPI
  schema.
- Telegram bot copy moved behind a replaceable `TelegramBotMessages` bean — it previously carried
  a third party's brand.
- Module cycle between `user` and `authentication` broken.

### Added

- CI: build and test on every pull request, plus a job that applies all migrations against
  PostgreSQL 18 (the suite runs on H2 and never executes them).
- Test count went from 106 to 174.

### Known limitations

- Rate limiting is in-memory and therefore per instance. Declare a `RateLimiter` bean backed by a
  shared store for a clustered deployment.
- Registration still reveals whether an email is taken (`409 Email already registered`).
- The OTP request limit answers 409 where the newer limits answer 429.
