package kz.innlab.starter.autoconfigure

import java.util.concurrent.Executor
import kz.innlab.starter.config.AsyncConfig
import org.springframework.beans.factory.annotation.Qualifier
import tools.jackson.databind.ObjectMapper
import kz.innlab.starter.authentication.controller.AccountManagementController
import kz.innlab.starter.authentication.controller.AuthController
import kz.innlab.starter.authentication.controller.TelegramGatewayCallbackController
import kz.innlab.starter.authentication.cookie.AuthCookieWriter
import kz.innlab.starter.authentication.exception.AuthExceptionHandler
import kz.innlab.starter.authentication.exception.NotFoundExceptionHandler
import kz.innlab.starter.authentication.filter.ApiAccessDeniedHandler
import kz.innlab.starter.authentication.filter.ApiAuthenticationEntryPoint
import kz.innlab.starter.authentication.filter.RequiredActionFilter
import kz.innlab.starter.authentication.repository.RefreshTokenRepository
import kz.innlab.starter.authentication.repository.VerificationCodeRepository
import kz.innlab.starter.authentication.service.AccountManagementService
import kz.innlab.starter.authentication.service.AuthTokenIssuer
import kz.innlab.starter.authentication.service.CodeDispatcher
import kz.innlab.starter.authentication.service.EmailService
import kz.innlab.starter.authentication.service.OtpDeliveryChannel
import kz.innlab.starter.authentication.service.OtpDeliveryService
import kz.innlab.starter.authentication.service.PasswordRecoveryService
import kz.innlab.starter.authentication.service.ReauthenticationService
import kz.innlab.starter.authentication.service.RefreshTokenFamilyRevoker
import kz.innlab.starter.authentication.service.RefreshTokenService
import kz.innlab.starter.authentication.service.SmsService
import kz.innlab.starter.authentication.service.TelegramGatewayReportService
import kz.innlab.starter.authentication.service.TelegramGatewayService
import kz.innlab.starter.authentication.service.TokenService
import kz.innlab.starter.authentication.service.VerificationAttemptRecorder
import kz.innlab.starter.authentication.service.VerificationCodeService
import kz.innlab.starter.authentication.service.WhatsAppService
import kz.innlab.starter.authentication.cookie.AuthResponseCookieAdvice
import kz.innlab.starter.config.AuthCookieProperties
import kz.innlab.starter.config.AuthSecurityProperties
import kz.innlab.starter.config.AuthTokenProperties
import kz.innlab.starter.config.JwtIdentityProperties
import kz.innlab.starter.config.OtpDeliveryProperties
import kz.innlab.starter.config.TelegramGatewayProperties
import kz.innlab.starter.config.RateLimitProperties
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.config.VerificationProperties
import kz.innlab.starter.shared.client.ClientAddressResolver
import kz.innlab.starter.shared.client.RequestClientAddressResolver
import kz.innlab.starter.shared.ratelimit.InMemoryRateLimiter
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.shared.event.ApplicationEventDomainEventPublisher
import kz.innlab.starter.shared.event.DomainEventPublisher
import kz.innlab.starter.shared.event.DomainEvents
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.user.service.RefreshTokenRevoker
import org.springframework.context.ApplicationEventPublisher
import kz.innlab.starter.user.repository.UserRepository
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import kz.innlab.starter.config.PasswordProperties
import kz.innlab.starter.shared.password.LengthPasswordPolicy
import kz.innlab.starter.shared.password.PasswordPolicy
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.oauth2.jwt.JwtEncoder
import java.util.Optional

/**
 * Core authentication beans — always registered.
 *
 * Every bean is declared explicitly with @ConditionalOnMissingBean instead of being picked up by
 * a package scan, so a consumer application can replace any one of them by declaring its own.
 * Method names are the bean names and must stay stable: @Qualifier and
 * @ConditionalOnMissingBean(name = …) resolve by name here and in consumer code
 * (AutoConfigurationContractTest pins them).
 *
 * The classes themselves keep their @Service/@Component annotations even though nothing scans
 * for them: the Kotlin `spring` compiler plugin uses those annotations to make the classes open,
 * and a class carrying @Transactional only on its methods would otherwise be final and could not
 * be proxied.
 */
@Configuration(proxyBeanMethods = false)
class AuthCoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    fun afterCommitRunner(): AfterCommitRunner = AfterCommitRunner()

    /** Per-instance by default; replace with a shared-store implementation for a cluster. */
    @Bean
    @ConditionalOnMissingBean
    fun rateLimiter(): RateLimiter = InMemoryRateLimiter()

    /**
     * Length bounds from `app.auth.password.*`; declare a [PasswordPolicy] bean to add rules
     * (a breached-password list, say). Checked wherever a password is set, never at login.
     */
    @Bean
    @ConditionalOnMissingBean
    fun passwordPolicy(passwordProperties: PasswordProperties): PasswordPolicy =
        LengthPasswordPolicy(passwordProperties)

    /**
     * In-process delivery through Spring application events. Declare a [DomainEventPublisher] bean
     * to send the events to Kafka, RabbitMQ, Redis or another broker instead.
     */
    @Bean
    @ConditionalOnMissingBean
    fun domainEventPublisher(applicationEventPublisher: ApplicationEventPublisher): DomainEventPublisher =
        ApplicationEventDomainEventPublisher(applicationEventPublisher)

    @Bean
    @ConditionalOnMissingBean
    fun domainEvents(domainEventPublisher: DomainEventPublisher, afterCommitRunner: AfterCommitRunner): DomainEvents =
        DomainEvents(domainEventPublisher, afterCommitRunner)

    @Bean
    @ConditionalOnMissingBean
    fun tokenService(
        jwtEncoder: JwtEncoder,
        authTokenProperties: AuthTokenProperties,
        jwtIdentityProperties: JwtIdentityProperties
    ): TokenService = TokenService(jwtEncoder, authTokenProperties, jwtIdentityProperties)

    @Bean
    @ConditionalOnMissingBean
    fun refreshTokenFamilyRevoker(
        refreshTokenRepository: RefreshTokenRepository
    ): RefreshTokenFamilyRevoker = RefreshTokenFamilyRevoker(refreshTokenRepository)

    @Bean
    @ConditionalOnMissingBean
    fun refreshTokenService(
        refreshTokenRepository: RefreshTokenRepository,
        familyRevoker: RefreshTokenFamilyRevoker,
        authTokenProperties: AuthTokenProperties
    ): RefreshTokenService = RefreshTokenService(refreshTokenRepository, familyRevoker, authTokenProperties)

    @Bean
    @ConditionalOnMissingBean
    fun authTokenIssuer(tokenService: TokenService, refreshTokenService: RefreshTokenService): AuthTokenIssuer =
        AuthTokenIssuer(tokenService, refreshTokenService)

    @Bean
    @ConditionalOnMissingBean
    fun verificationAttemptRecorder(
        verificationCodeRepository: VerificationCodeRepository
    ): VerificationAttemptRecorder = VerificationAttemptRecorder(verificationCodeRepository)

    /**
     * Where the per-client limits find the client: the current request's remote address, null
     * outside a request. `X-Forwarded-For` is not read here — the code-send limit never honoured it;
     * `app.auth.telegram.trust-forwarded-headers` stays a Telegram-session setting
     * (TelegramAuthController). A consumer's ClientAddressResolver bean replaces it.
     */
    @Bean
    @ConditionalOnMissingBean
    fun clientAddressResolver(): ClientAddressResolver = RequestClientAddressResolver()

    @Bean
    @ConditionalOnMissingBean
    fun verificationCodeService(
        verificationCodeRepository: VerificationCodeRepository,
        attemptRecorder: VerificationAttemptRecorder,
        passwordEncoder: PasswordEncoder,
        verificationProperties: VerificationProperties,
        rateLimiter: RateLimiter,
        rateLimitProperties: RateLimitProperties,
        telegramProperties: TelegramAuthProperties,
        clientAddressResolver: ClientAddressResolver
    ): VerificationCodeService = VerificationCodeService(
        verificationCodeRepository, attemptRecorder, passwordEncoder, verificationProperties,
        rateLimiter, rateLimitProperties, telegramProperties, clientAddressResolver
    )

    @Bean
    @ConditionalOnMissingBean
    fun otpDeliveryService(
        whatsAppService: Optional<WhatsAppService>,
        smsService: SmsService,
        channels: List<OtpDeliveryChannel>,
        otpDeliveryProperties: OtpDeliveryProperties
    ): OtpDeliveryService = OtpDeliveryService(whatsAppService, smsService, channels, otpDeliveryProperties)

    /**
     * Phone OTP through the Telegram Gateway — channel `telegram` in `app.auth.otp.delivery-order`.
     * OtpDeliveryService collects it as one of its List<OtpDeliveryChannel>, so a missing bean is
     * silent: "telegram" is then skipped (ConditionalBeanContractTest pins presence).
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = ["app.auth.telegram-gateway.enabled"], havingValue = "true")
    class TelegramGateway {

        @Bean
        @ConditionalOnMissingBean
        fun telegramGatewayService(
            properties: TelegramGatewayProperties,
            verificationAttemptRecorder: VerificationAttemptRecorder
        ): TelegramGatewayService = TelegramGatewayService(
            properties, TelegramGatewayService.defaultRestClient(properties), verificationAttemptRecorder
        )

        @Bean
        @ConditionalOnMissingBean
        fun telegramGatewayReportService(
            properties: TelegramGatewayProperties,
            verificationCodeRepository: VerificationCodeRepository,
            verificationCodeService: VerificationCodeService,
            otpDeliveryService: OtpDeliveryService,
            afterCommitRunner: AfterCommitRunner
        ): TelegramGatewayReportService = TelegramGatewayReportService(
            properties, verificationCodeRepository, verificationCodeService, otpDeliveryService, afterCommitRunner
        )

        /** Delivery reports at `callback-url`; public, authenticated by the report signature. */
        @Bean
        @ConditionalOnMissingBean
        fun telegramGatewayCallbackController(
            properties: TelegramGatewayProperties,
            reportService: TelegramGatewayReportService,
            objectMapper: ObjectMapper
        ): TelegramGatewayCallbackController = TelegramGatewayCallbackController(properties, reportService, objectMapper)
    }

    /**
     * The one way codes reach [EmailService] and [OtpDeliveryService]: after commit, in the
     * background where the answer must not depend on it, failures logged (see its KDoc).
     */
    @Bean
    @ConditionalOnMissingBean
    fun codeDispatcher(
        emailService: EmailService,
        otpDeliveryService: OtpDeliveryService,
        afterCommitRunner: AfterCommitRunner,
        @Qualifier(AsyncConfig.STARTER_EXECUTOR) codeSendExecutor: Executor
    ): CodeDispatcher = CodeDispatcher(emailService, otpDeliveryService, afterCommitRunner, codeSendExecutor)

    @Bean
    @ConditionalOnMissingBean
    fun reauthenticationService(
        userRepository: UserRepository,
        verificationCodeService: VerificationCodeService,
        codeDispatcher: CodeDispatcher,
        passwordEncoder: PasswordEncoder,
        rateLimiter: RateLimiter,
        rateLimitProperties: RateLimitProperties
    ): ReauthenticationService = ReauthenticationService(
        userRepository, verificationCodeService, codeDispatcher, passwordEncoder, rateLimiter, rateLimitProperties
    )

    /** Core, not LocalAuth: the deprecated delegates on [AccountManagementService] need it. */
    @Bean
    @ConditionalOnMissingBean
    fun passwordRecoveryService(
        userRepository: UserRepository,
        verificationCodeService: VerificationCodeService,
        codeDispatcher: CodeDispatcher,
        passwordEncoder: PasswordEncoder,
        refreshTokenRevoker: RefreshTokenRevoker,
        rateLimiter: RateLimiter,
        domainEvents: DomainEvents,
        passwordPolicy: PasswordPolicy
    ): PasswordRecoveryService = PasswordRecoveryService(
        userRepository, verificationCodeService, codeDispatcher, passwordEncoder,
        refreshTokenRevoker, rateLimiter, domainEvents, passwordPolicy
    )

    @Bean
    @ConditionalOnMissingBean
    fun accountManagementService(
        userRepository: UserRepository,
        verificationCodeService: VerificationCodeService,
        codeDispatcher: CodeDispatcher,
        passwordEncoder: PasswordEncoder,
        refreshTokenRevoker: RefreshTokenRevoker,
        domainEvents: DomainEvents,
        reauthenticationService: ReauthenticationService,
        passwordRecoveryService: PasswordRecoveryService,
        passwordPolicy: PasswordPolicy
    ): AccountManagementService = AccountManagementService(
        userRepository, verificationCodeService, codeDispatcher, passwordEncoder,
        refreshTokenRevoker, domainEvents, reauthenticationService, passwordRecoveryService, passwordPolicy
    )

    // --- web layer ---

    @Bean
    @ConditionalOnMissingBean
    fun authExceptionHandler(): AuthExceptionHandler = AuthExceptionHandler()

    @Bean
    @ConditionalOnMissingBean
    fun notFoundExceptionHandler(): NotFoundExceptionHandler = NotFoundExceptionHandler()

    @Bean
    @ConditionalOnMissingBean
    fun apiAccessDeniedHandler(objectMapper: ObjectMapper): ApiAccessDeniedHandler =
        ApiAccessDeniedHandler(objectMapper)

    @Bean
    @ConditionalOnMissingBean
    fun apiAuthenticationEntryPoint(objectMapper: ObjectMapper): ApiAuthenticationEntryPoint =
        ApiAuthenticationEntryPoint(objectMapper)

    @Bean
    @ConditionalOnMissingBean
    fun requiredActionFilter(
        properties: AuthSecurityProperties,
        objectMapper: ObjectMapper
    ): RequiredActionFilter = RequiredActionFilter(properties, objectMapper)

    /**
     * Cookie mode. Missing this bean does not fail anything — every consumer injects it through
     * ObjectProvider and reads absence as "cookie mode off" — so when it was left out of the
     * explicit registration, logins simply stopped setting Set-Cookie with no error anywhere.
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(name = ["app.auth.cookie.enabled"], havingValue = "true")
    fun authCookieWriter(
        props: AuthCookieProperties,
        authTokenProperties: AuthTokenProperties
    ): AuthCookieWriter = AuthCookieWriter(props, authTokenProperties)

    @Bean
    @ConditionalOnMissingBean
    fun authResponseCookieAdvice(cookieWriter: ObjectProvider<AuthCookieWriter>): AuthResponseCookieAdvice =
        AuthResponseCookieAdvice(cookieWriter)

    @Bean
    @ConditionalOnMissingBean
    fun authController(
        refreshTokenService: RefreshTokenService,
        authTokenIssuer: AuthTokenIssuer,
        cookieWriter: ObjectProvider<AuthCookieWriter>
    ): AuthController = AuthController(refreshTokenService, authTokenIssuer, cookieWriter)

    @Bean
    @ConditionalOnMissingBean
    fun accountManagementController(
        accountManagementService: AccountManagementService,
        reauthenticationService: ReauthenticationService
    ): AccountManagementController = AccountManagementController(accountManagementService, reauthenticationService)
}
