# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Spring Boot 4.2.0 auth starters in **Kotlin 2.4.21** (Java 25) with JWT authentication, multi-provider login (Google, Apple, email+password, email OTP, phone OTP), push notifications (Firebase), and email (SMTP/IMAP). Uses PostgreSQL 18 with Flyway migrations and UUID v7 primary keys.

Since 0.2.0 the repository is a Maven reactor that publishes two libraries — `kz.innlab:auth-spring-boot-starter` (the core) and `kz.innlab:notification-spring-boot-starter` (push, topics, preferences, mail API, IMAP) — plus a runnable, unpublished `demo-app`. Nothing lives in a root `src/` any more.

## Build & Run Commands

```bash
# Start PostgreSQL (required for local dev)
docker compose up -d

# Run the demo-app (the only runnable module; the starters have spring-boot.run.skip=true).
# The dev profile must be set explicitly — no default profile for safety.
# Dev DB defaults (template/template on localhost:5432) match docker-compose.yml; with a .env, run `set -a; source .env; set +a` first (Spring does not read .env)
# A postgres_data volume created with other credentials needs `docker compose down -v`
SPRING_PROFILES_ACTIVE=dev ./mvnw -pl demo-app -am spring-boot:run

# Run all tests of every module (H2 in-memory, no Docker needed): 499 tests — core 366, notification 131, demo-app 2; ~2 min
./mvnw clean verify

# Run the tests of one module
./mvnw test -pl auth-spring-boot-starter
./mvnw test -pl notification-spring-boot-starter -am   # -am builds the core (and runs its tests) first; without it Maven takes the core and its test-jar from ~/.m2, possibly stale

# Run a single test class (in the module that holds it)
./mvnw test -pl auth-spring-boot-starter -Dtest=AccountManagementIntegrationTest
./mvnw test -pl notification-spring-boot-starter -am -Dtest=MailIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false

# Run a single test method. Test names are backticked sentences: quote the pattern, a trailing * is enough.
# A name that matches nothing runs 0 tests and still reports BUILD SUCCESS — check "Tests run".
./mvnw test -pl auth-spring-boot-starter -Dtest='AccountManagementIntegrationTest#change password success*'

# Compile only
./mvnw clean compile
```

The demo-app listens on port **7070** (`demo-app/src/main/resources/application-dev.yaml`; override with `-Dspring-boot.run.arguments=--server.port=…`). Swagger UI at `/swagger-ui.html`.

## Architecture

A Maven reactor (parent `pom.xml`, `kz.innlab:auth-spring-boot-starter-parent`, packaging `pom`) with three modules:

- **`auth-spring-boot-starter/`** - the core: `kz.innlab.starter.authentication`, `.user`, `.shared`, `.config`, the core's `autoconfigure/`, its `AutoConfiguration.imports` (`AuthAutoConfiguration`, `CoreDefaultsAutoConfiguration`) and `src/main/resources/db/migration-auth/` (all migrations, notification tables included). `spring-boot-starter-mail` is `optional`; no Firebase, no jsoup.
- **`notification-spring-boot-starter/`** - the package `kz.innlab.starter.notification` and its own `AutoConfiguration.imports` (`NotificationAutoConfiguration`); depends on the core and brings `firebase-admin`, `spring-boot-starter-mail`, `jsoup`. Its tests get the core's shared test utilities (`ConsumerContext.kt`, the scanning test `AuthStarterApplication`, the H2 `application.yaml`) from the core's `test-jar`, whose contents are an explicit include list in the core's pom — a new shared test file goes on that list.
- **`demo-app/`** - `AuthStarterApplication` and `src/main/resources/application*.yaml`; depends on both starters; never published (`maven.deploy.skip`).

Packages are the same as before the split. The domain packages under `kz/innlab/starter/`:

- **authentication/** (core) - All auth flows (local, Google, Apple, phone OTP, Telegram), token management (JWT + refresh token rotation), account management (password/email/phone change), verification codes
- **user/** (core) - User entity, profile endpoint, roles, providers
- **notification/** (notification module) - Firebase Cloud Messaging push notifications and email sending/receiving (SMTP/IMAP)

Each package follows the same internal structure: `controller/`, `dto/`, `model/`, `repository/`, `service/`.

Dependency directions are one-way:
- `authentication` → `user`. The `user` package must never import from `authentication` — it talks back through the `RefreshTokenRevoker` port instead.
- `notification-spring-boot-starter` → `auth-spring-boot-starter`. The core never imports `kz.innlab.starter.notification` (`AutoConfigurationContractTest` checks it); it reaches notification only through its ports — `DeviceRegistrationRevoker`, `EmailService`, `AuthorizationRulesCustomizer` — whose defaults live in `CoreDefaultsAutoConfiguration` and give way to the notification beans.

Wiring:
- **AuthAutoConfiguration.kt** + **autoconfigure/** - `AuthCoreAutoConfiguration`, `AuthProvidersAutoConfiguration`, `UserAutoConfiguration` declare the core's beans as `@Bean` methods. A new `@Service`/`@Component` is not registered until a `@Bean` method here declares it.
- **notification/autoconfigure/NotificationAutoConfiguration** - the notification module's own `@AutoConfiguration(after = AuthAutoConfiguration, before = CoreDefaultsAutoConfiguration)`, listed in `AutoConfiguration.imports`; it imports `notification/config/` (`NotificationConfig`, `MailConfig`, `FirebaseConfig`) and the module's production check. Nothing outside `kz.innlab.starter.notification` may reference that package (`AutoConfigurationContractTest` checks it) — notification depends on the core, never the other way. Its beans that implement a core port (`deviceTokenService`, `smtpMailService`, `externalMailService`) are `@Fallback`, so a consumer's own port bean wins.
- **CoreDefaultsAutoConfiguration** - defaults of the core's ports (`noOpDeviceRegistrationRevoker`, `smtpEmailService`, `consoleEmailService`, `verificationEmailMessages`, and `javaMailSender` built from `app.mail.smtp.*`), a separate `@AutoConfiguration(after = AuthAutoConfiguration)`: `@ConditionalOnMissingBean` sees only beans registered earlier, so a default declared in a core configuration would sit next to the notification bean (`deviceTokenService`, `smtpMailService`, `externalMailService`) instead of giving way. The core runs without the notification auto-configuration — `coreOnlyContextRunner()` in tests (`AuthAutoConfiguration` + `CoreDefaultsAutoConfiguration`); `consumerContextRunner()` takes the starter's auto-configurations from `AutoConfiguration.imports`.

Cross-cutting concerns:
- **config/** - Security config, RSA key config, CORS, async executor, provider configs (Google, Apple, Firebase, email). All config properties are under the `app.*` namespace in `application.yaml`.
- **shared/** - `BaseEntity` (UUID v7 + `Persistable` for JPA new-entity detection), error DTO/exceptions, `AfterCommitRunner`, phone normalization

### Key Design Decisions

- **Email is the universal identity key** for account linking. One email = one user across all providers. Phone-only users have `email = ""` with a partial unique index.
- **Refresh token rotation** with reuse detection: used tokens within 10s grace window return 409; reuse after grace revokes all user tokens. The revocation runs in its own transaction (`RefreshTokenFamilyRevoker`) — the detection path ends by throwing, and an in-transaction delete would be rolled back with it.
- **Credential-checking endpoints are attempt-limited**: `/auth/local/login` (per email), `/users/me/change-password` (per user) and every one-time-code check in `VerificationCodeService` (per identifier + purpose, across codes — the per-code counter alone resets with each new code) go through the `RateLimiter` bean and answer 429 with `Retry-After` once the limit is hit; a success clears the counter. The default implementation is in-memory, so limits are per instance — declare a `RateLimiter` bean backed by a shared store for a cluster. Tunable via `app.auth.rate-limit.*`.
- **Provider linking lives on `User.linkProvider(provider, providerId)`**, not inline at each call site — twelve places used to add the provider by hand and some forgot the provider id. A new Google identity whose email matches an existing account gets 409 on sign-in; it is linked only explicitly (`POST /users/me/providers/google`, signed in, Google-verified email equal to the user's) or by `app.auth.google.link-by-verified-email`, which never applies to unverified-email accounts (pre-registration takeover) or admins.
- **Roles are open-ended**: `Role` is a class with `USER`/`ADMIN` constants, not an enum, because an enum in the jar could not be extended by a consumer. Other roles are rows in `roles` (`RoleDefinition`), created and deleted at runtime through `RoleService` / `/api/v1/admin/roles`; `USER`/`ADMIN` are never deletable and are treated as existing even without a row (the H2 test schema has none). `RoleService.requireKnown` runs on every assignment (`AdminUserService.createUser`, `AdminUserService.updateRoles`) and share-locks the roles it checks; `delete` write-locks the role, then counts holders in a separate statement and refuses if any. The foreign key `user_roles.role → roles.name` backs this up in PostgreSQL. `RoleConverter` stores the name in `user_roles.role`.
- **Bot copy is a replaceable `TelegramBotMessages` bean**, so the starter does not message a consumer's users under someone else's brand; the `message` texts of the Telegram login API are the replaceable `TelegramAuthMessages` bean.
- **Telegram login is two beans**: `TelegramBotConversation` is the bot's dialog (`/start`, contact, other messages — only `TelegramWebhookController` calls it); `TelegramAuthService` is the site's side (session, status, verify, resend). `TelegramVerifyError` carries the HTTP status of each `/verify` refusal and is written to JSON by name.
- **Entities carry `@Version` and inherit identity semantics from `BaseEntity`**: optimistic locking guards the read-modify-write flows that update a user from several places, and `equals`/`hashCode` are id-based in one place rather than copy-pasted into some entities and missing from others.
- **Auto-configuration registers beans explicitly, never by package scan**: `AuthAutoConfiguration` `@Import`s the feature configurations under `autoconfigure/` plus the infrastructure ones under `config/`. Every bean uses `@ConditionalOnMissingBean`, so a consumer application can replace any of them. Bean names equal the decapitalized class name and are load-bearing (`@Qualifier`, `@Async`, `@ConditionalOnMissingBean(name = …)`) — `AutoConfigurationContractTest` pins them.
- **The auto-configuration contract is tested from the consumer's position**, in `<module>/src/test/kotlin/kz/innlab/consumer/` of each starter: contexts are built from the auto-configurations listed in `AutoConfiguration.imports` (`consumerContextRunner()`), from the core's alone (`coreOnlyContextRunner()`) or from `ConsumerApplication`, never from `AuthStarterApplication` — whose `@SpringBootApplication` scan of `kz.innlab.starter` backfills any bean the auto-configuration forgets and hid a dead cookie mode through a green 174-test suite in 0.1.0. `AutoConfigurationCoverageTest` audits every stereotype-annotated class against a real consumer context; a class that is intentionally not registered goes in its `intentionallyUnregistered` map with a reason. A bean injected as `ObjectProvider`/`Optional` needs an explicit presence test (`ConditionalBeanContractTest`) — its absence is silent, not fatal.
- **`@Service`/`@Component` annotations stay on the classes even though nothing scans for them**: the Kotlin `spring` compiler plugin uses them to make classes open. Removing one from a class whose `@Transactional` sits on its methods would make it final, and proxying would fail at runtime.
- **Settings are typed `@ConfigurationProperties`, not scattered `@Value`**: `AuthTokenProperties`, `VerificationProperties`, `TelegramAuthProperties`, `DeviceTokenProperties` join the existing `MailProperties`/`CorsProperties`/`AuthCookieProperties`/`AuthSecurityProperties`. All are `@Validated`, so a nonsensical value (negative lifetime, zero attempt limit) fails at startup rather than at first use. Nested property objects need `@field:Valid` or their constraints are skipped silently.
- **One-time codes live in one place**: `VerificationCodeService` owns codes for every channel (email, phone OTP, Telegram) in the `verification_codes` table, keyed by identifier + purpose. Attempt counting runs in its own transaction (`VerificationAttemptRecorder`) so the brute-force limit survives the rollback that a failed verification triggers. Telegram login is purpose `TELEGRAM_LOGIN`, keyed by the Telegram user id; the session holds only `verificationId`. A send a webhook triggers goes through `createCodeForClient` with the address that opened the session — the webhook's HTTP client is Telegram. `createCode`/`verifyCode` refusals (cooldown, send limit, wrong code, budget) do not mark the caller's transaction rollback-only, so a flow with its own error format (Telegram) can catch them.
- **Token issuance goes through `AuthTokenIssuer`** — every provider (local, Google, Apple, phone, Telegram) delegates there, and so does token refresh (`AuthTokenIssuer.refresh`), so JWT contents change in one place.
- **Work that may leave the process goes through a port, never a broker client**: `DomainEventPublisher` (core, `user.*` events), `PushJobPublisher` and `MailJobPublisher` (notification). Each has an in-process default (`ApplicationEventDomainEventPublisher`, `AsyncPushJobPublisher`, `AsyncMailJobPublisher`); a consumer's bean routes the same work to Kafka/RabbitMQ/Redis. The starter calls every port after commit (`DomainEvents.raise`, `afterCommitRunner.run { publisher.publish(job) }`), and the workers (`NotificationDispatcher.dispatch`, `MailDispatcher.dispatch`) are synchronous so a broker listener can call them. Events carry ids, never email or phone. The async publishers are `open` classes without a stereotype: a package scan must not register them where their dispatcher is absent. Tracked mail is one `TrackedMailService` (history, after commit, `MailJobPublisher`, `sendCode`) over a `MailTransport` — `SmtpMailTransport` or `ExternalMailTransport`; `SmtpMailService`/`ExternalMailService` differ only in the transport, and `MailDispatcher` (retries; `MailOutcomeUnknownException` is not retried) serves either.
- **Account creation on self sign-up goes through `UserProvisioningService.register`**, which asks `RegistrationPolicy` and raises `UserRegisteredEvent`; invariants on the account (`changePassword`, `markEmailVerified`, `replaceRoles`, `dropUnprovenCredentials`) live on `User`, like `linkProvider`. `UserProvisioningService` holds every provider's find-or-create and is what the `authentication` providers call; `UserService` keeps `findById` and deprecated delegates, admin creation is `AdminUserService.createUser`.
- **External I/O never runs inside a transaction.** SMTP, FCM, Telegram and SMS calls are deferred with `AfterCommitRunner`; token verification (Google certs, Apple JWKS) happens before the transactional work starts. `AfterCommitRunner` runs an action at once when called from inside an action it already runs after commit: Spring fires `afterCommit` over a snapshot, so a nested registration never ran, and the double deferral in `EmailOtpService` → mail service silently dropped every code email in 0.1.7. Code email copy is the replaceable `VerificationEmailMessages` bean.
- **Every one-time code is sent through `CodeDispatcher`**, never by calling `EmailService` / `OtpDeliveryService` directly: it defers to after commit, runs the send on `authStarterTaskExecutor` in `Mode.BACKGROUND` (the anti-enumeration flows, so mail latency does not tell a real account from a decoy), and logs a failure instead of propagating it — a throwing provider never gives a 500. `EmailService` implementations therefore send at once and may throw (contract in its KDoc); `SmtpEmailService` no longer defers itself. The one exception is the Telegram Gateway fallback (`OtpDeliveryService.sendCodeAfter` from `TelegramGatewayReportService`).
- **`AccountManagementService` is identity change only** (password, email, phone): unauthenticated recovery is `PasswordRecoveryService` (what `LocalAuthController` calls) and the re-authentication policy is `ReauthenticationService`. The recovery and `requestReauthCode` methods left on `AccountManagementService` are `@Deprecated` delegates for one release.
- **`@Async` uses the bounded `authStarterTaskExecutor`** (`AsyncConfig`), not Spring's unbounded default.
- **Phone OTP channels are tried in `app.auth.otp.delivery-order`** (default `[whatsapp, sms]`): `OtpDeliveryService` wraps `WhatsAppService`/`SmsService` as `whatsapp`/`sms` and takes every `OtpDeliveryChannel` bean (the Telegram Gateway is `telegram`). A listed channel without a bean is skipped; an order with none fails at startup.
- **SMS/Email services are interfaces** with console-logging defaults. Real providers plug in via `@Bean` (the default uses `@ConditionalOnMissingBean`). The console fallbacks never log the code itself.
- **Virtual threads** are enabled (`spring.threads.virtual.enabled: true`).
- **Dev profile** uses in-memory RSA keys, `dev-code` OTP overrides, and console logging for SMS/email/push.
- **Kotlin compiler plugins**: `spring` (open classes), `jpa` (no-arg constructors), `all-open` for JPA entities.

### Security Posture

- **No default Spring profile.** `SPRING_PROFILES_ACTIVE` must be set explicitly; a `:dev` fallback would silently enable the fixed `123456` OTP override in production.
- **`ProductionSafetyConfig` refuses to start under a production profile** (`prod`/`production` by default, `app.security.production-profiles` to change; `ProductionProfiles` is the one check, also used by `RsaKeyConfig`) when a `dev-code` override is set, Telegram is enabled without a webhook secret, or console SMS/mail fallbacks are serving real traffic. The `MailService` check belongs to notification (`NotificationProductionSafetyCheck`), not to the core guard. The fallback checks are waived **per channel** (`app.security.console-fallbacks.allow-sms|allow-email|allow-mail`) because most applications use some channels and not others; `app.security.allow-console-fallbacks=true` waives all three and stays only for compatibility. Which channels an application uses is not derivable from config — `change-phone` sends an OTP whether or not the phone provider is enabled — so the waiver is the operator's statement, not a guess.
- **Authorization is fail-secure**: `anyRequest` is `authenticated`. Consumers open extra paths via `app.auth.security.public-paths`. Only `/actuator/health*` is public by default.
- **Swagger/OpenAPI is not public** unless `app.auth.security.public-api-docs=true` (set in the dev profile). Admin rules are registered before every `permitAll`, so a broad `public-paths` entry cannot open them.
- **`AuthExceptionHandler` is scoped to `kz.innlab.starter`** so it never echoes a consumer's exception messages; the JSON 404 for unmapped paths lives in the separate, lowest-precedence `NotFoundExceptionHandler`.
- **Identity changes need re-authentication**: change-email/phone requests require `currentPassword` or a `REAUTH` code (`/users/me/reauth/request`); accounts with no password, email or phone may add one only within 5 minutes of login, judged by the access token's `auth_time` claim, which `refresh_tokens.authenticated_at` carries across rotations.
- **Admin authorization is double**: URL rules in `SecurityConfig` (module rules via `AuthorizationRulesCustomizer` beans — the notification paths live in `NotificationAuthorizationRules` — applied after the core's admin rules and before every `permitAll`) and `@PreAuthorize("hasRole('ADMIN')")` on the handlers (`MethodSecurityConfig`), so admin endpoints stay closed if the starter's chain is disabled or replaced. Account-handover admin actions also need a recent login (`auth_time`), enforced by `FreshLoginGuard` **inside the services** — consumers call `AdminUserService` directly, so a controller-only check is bypassed.
- **Cookie mode never feeds the access cookie to the resource server's `BearerTokenResolver`**: the resource server exempts from CSRF every request its resolver finds a token in. `AccessTokenCookieFilter` copies the cookie into the `Authorization` header after `CsrfFilter`. Test CSRF with the access cookie, not only the refresh cookie.
- **`application*.yaml` are for this repo's runnable app only** and live in `demo-app/src/main/resources/`; CI fails if one ships in either starter jar. Starter defaults belong in the `@ConfigurationProperties` classes.
- **Admin-only endpoints**: `/api/v1/admin/**`, `POST /api/v1/notifications/send/topic` (broadcast), `/api/v1/mail/inbox/**` (shared org mailbox), `/api/v1/mail/send/**` (outbound mail from the app domain), `/actuator/**` except health.
- **Ownership checks**: push send/multicast and topic subscribe only accept FCM tokens registered to the caller. An FCM token is unique; registering one another user holds takes it over.
- **Rate limits**: Telegram resend has a server-side cooldown plus a per-session cap; mail send has a per-user hourly quota and attachment caps (`app.mail.limits.*`).
- **Code sends are limited per client address and per purpose** (`VerificationCodeService.checkSendAllowed`, against SMS toll fraud). Flows that pretend to send a code to hide whether an account exists must call it too. The client address comes from the `ClientAddressResolver` port (`shared/client/`), the one place for it — services never read the servlet request; the default is `request.remoteAddr` (null outside a request, so jobs are not limited per client): behind a proxy, `server.forward-headers-strategy` must be set. An explicit address (`createCodeForClient`, the address that opened a Telegram session) wins over the resolver. IPv6 is bucketed per /64 (`ClientAddresses.bucket`).
- **`InMemoryRateLimiter` evicts lowest-count entries at capacity** rather than refusing new keys, which let a flood of fresh keys lock everyone else out.
- **`X-Forwarded-For` is ignored** unless `app.auth.telegram.trust-forwarded-headers=true` (set only behind a trusted proxy), and then only for the Telegram session limit (`TelegramAuthController`, ahead of the resolver); the default `ClientAddressResolver` never reads it, so the code-send limit keys on `remoteAddr` as before.

## Test Setup

Each module has its own tests under `<module>/src/test/kotlin`; the consumer-position contract tests are in `kz/innlab/consumer/` of both starters. Tests use H2 in-memory DB with Flyway disabled and `create-drop` DDL. External dependencies are mocked with `@MockitoBean` (GoogleIdTokenVerifier, AppleJwtDecoder, SmsService, EmailService). Email integration tests use GreenMail (in-process SMTP/IMAP) and Awaitility for async assertions.

## Database Migrations

Flyway migrations in `auth-spring-boot-starter/src/main/resources/db/migration-auth/` (V1 through V21), applied to the `auth` schema by the starter's own Flyway bean (`AuthFlywayConfig`). They include the notification tables (`device_tokens`, `notification_*`, `mail_history`), so those exist even without the notification module. Dev profile has `clean-on-validation-error: true`; prod uses strict validation. **Never edit a migration that shipped in a release** — every database that applied it fails checksum validation; add a new version instead. V3, V4, V10, V14 and V18 create or alter notification tables; they, V13 and every other released migration stay in `migration-auth` unchanged, even though the notification code moved. Future notification migrations get their own folder in the notification module and their own Flyway history table (ASB-11), not new versions in `migration-auth`.

The test suite never executes migrations (H2 `create-drop`), so a broken migration passes `./mvnw test`. CI (`.github/workflows/ci.yml`) has a separate job that applies every migration to PostgreSQL 18 and fails if any entity table lacks a `version` column — when adding a new entity, add its table to that job's `entity_tables` list.

## Releasing

Two libraries (`kz.innlab:auth-spring-boot-starter`, `kz.innlab:notification-spring-boot-starter`) are published to **Maven Central** as one deployment, each starter registered via its own `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. Since 0.2.1 the parent pom `kz.innlab:auth-spring-boot-starter-parent` is **not published** (`excludeArtifacts`; 0.2.0 and earlier shipped it): `flatten-maven-plugin` (configured in the parent's `pluginManagement`, `flattenMode` `ossrh`, `flattenDependencyMode` `direct`; each starter declares it in its `<build><plugins>`) publishes the starters' poms without `<parent>`, with every dependency versioned and the Central metadata resolved — a new published module must declare it too, or `check-staged-bundle.sh` fails. The core's `-tests.jar` goes to Central on purpose (the notification tests need the test-jar). `demo-app` exists only for local running and is never published. CI runs `./mvnw verify` from the root. Full steps: `DEPLOY_MVN.md`.

The version is written once, in the `revision` property of the parent `pom.xml` (CI-friendly: the parent's `<version>` and every module's `<parent><version>` are `${revision}`; never `versions:set`). `flatten-maven-plugin` resolves it in every pom that leaves the build — `ossrh` mode for the starters, `resolveCiFriendliesOnly` (declared `inherited=false` in the parent, and in `demo-app`) for the installed parent and `demo-app` — so no installed or published pom carries `${revision}`. `master` always holds the next release as `X.Y.Z-SNAPSHOT` with a `## X.Y.Z` section in `CHANGELOG.md`.

Releases go through **Flux CI** (`.flux-ci.yml`, release only; `ci.yml` and `security-scan.yml` stay in GitHub Actions), without a version-bump PR: Flux → CI/CD → Run pipeline on `master` **without variables** releases `X.Y.Z`. Job `check` (`scripts/ci/check-release-version.sh release.env`) takes `project.version`, cuts `-SNAPSHOT`, and fails unless it is `X.Y.Z`, every module resolves to it with `-Drevision`, `CHANGELOG.md` has `## X.Y.Z`, Maven Central has no such version yet (`repo1.maven.org/…/auth-spring-boot-starter/X.Y.Z/` 404; a network error fails, `MAVEN_CENTRAL_URL` overrides the base) and a `RELEASE_VERSION` passed anyway equals it; it hands `RELEASE_VERSION=X.Y.Z` to `stage` and `deploy` as a `reports:dotenv` artifact (computed once), and both build with `-Drevision=$RELEASE_VERSION`. `workflow:rules` allow only manual runs (`web`/`api`) of the default branch; the protected Flux variables `CENTRAL_TOKEN_USERNAME`, `CENTRAL_TOKEN_PASSWORD`, `GPG_PRIVATE_KEY`, `GPG_PASSPHRASE` are organization-scoped (INNLAB) on purpose, so other projects can publish with them, and reach only protected branches: whoever can merge into `master` of any project in the organization can read them. `stage` stages the bundle without credentials and runs `scripts/ci/check-staged-bundle.sh` (exactly the two starters, poms without `<parent>`, `${revision}` or `-SNAPSHOT`, every dependency versioned) and `scripts/ci/check-starter-jars.sh` (shared with `ci.yml`), then `deploy` starts **by itself** once both are green (`needs: [check, stage]`, no Play, no confirmation; `resource_group: maven-central`, no retry) and runs `./mvnw clean deploy -P release` with the tests — a Run pipeline on `master` is an upload to Central. Flux has no tag pipelines and the pipeline pushes nothing to git: after Publish, `git tag vX <deployed commit> && git push origin vX` by hand, then a PR into `master` raising `revision` to the next `-SNAPSHOT` with a new `CHANGELOG.md` section and the dependency snippets moved to `X` (until then `check` refuses: X is on Central). The deployment stops at VALIDATED; Publish on Central stays manual. `scripts/ci/test-release-checks.sh` self-tests the checks (CI runs it). The manual deploy below is the fallback.

```bash
JAVA_HOME="$(/usr/libexec/java_home -v 25)" ./mvnw clean deploy -P release -Drevision=X -DskipTests
```

Deploy from the root only. The `release` profile signs with GPG and uploads to Sonatype with `autoPublish=false`: the deployment stops at VALIDATED and must be published by hand at central.sonatype.com/publishing/deployments, after checking it lists both starters and no parent pom. Central is immutable — a published version can never be replaced. Nothing is bumped before a release: `-Drevision=X` builds `master`'s `X-SNAPSHOT` as `X` (without it Central rejects the snapshot). After it, the PR that raises `revision` moves the dependency snippets in README, `INSTALL_INSTRUCTION.md`, `PACKAGE_USAGE.md`, `MAIL_API_README.md` to `X` and dates its `CHANGELOG.md` heading. Dry run without uploading: `DEPLOY_MVN.md` step 1.

## Renaming the Project

`scripts/rename-project.sh` was written for the single-module template and **does not support the multi-module layout yet**: run in this repository it prints "rename-project.sh does not support the multi-module layout yet" and exits with code 1 without changing anything. It needs updating before use:

```bash
./scripts/rename-project.sh <new_package> <new_project_name>
# e.g., ./scripts/rename-project.sh com.innlab.cakeup cakeup   → exit 1 on the module layout
```
