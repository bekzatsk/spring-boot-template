package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.AuthResponse
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.user.model.AuthProvider
import kz.innlab.starter.user.model.RequiredAction
import kz.innlab.starter.user.model.User
import kz.innlab.starter.user.repository.UserRepository
import kz.innlab.starter.user.service.UserProvisioningService
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import kz.innlab.starter.config.AuthTokenProperties
import kz.innlab.starter.config.RateLimitProperties
import kz.innlab.starter.shared.ratelimit.RateLimitExceededException
import kz.innlab.starter.shared.ratelimit.RateLimiter
import kz.innlab.starter.shared.password.PasswordPolicy
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
@ConditionalOnProperty(name = ["app.auth.local.enabled"], havingValue = "true", matchIfMissing = true)
class LocalAuthService(
    @Qualifier("localAuthenticationManager")
    private val authenticationManager: AuthenticationManager,
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val authTokenIssuer: AuthTokenIssuer,
    private val verificationCodeService: VerificationCodeService,
    private val codeDispatcher: CodeDispatcher,
    private val authTokenProperties: AuthTokenProperties,
    private val rateLimiter: RateLimiter,
    private val rateLimitProperties: RateLimitProperties,
    private val userProvisioningService: UserProvisioningService,
    private val passwordPolicy: PasswordPolicy
) {

    /** Register a new LOCAL email+password user. Existing accounts require a separate, authenticated linking flow. */
    @Transactional
    fun register(email: String, rawPassword: String, name: String?): AuthResponse {
        passwordPolicy.check(rawPassword)
        if (userRepository.findByEmailIgnoreCase(email) != null) {
            throw IllegalStateException("Email already registered")
        }
        val newUser = User(email = email)
        newUser.linkProvider(AuthProvider.LOCAL)
        newUser.name = name
        newUser.passwordHash = passwordEncoder.encode(rawPassword)
        // Registration proves nothing about the address, whether or not verification is enforced.
        // Email-OTP login relies on this flag to tell a pre-registered account from a proven one.
        newUser.emailVerified = false
        if (authTokenProperties.emailVerification.enabled) {
            // The required action gates protected APIs until email ownership is verified.
            newUser.requiredActions.add(RequiredAction.VERIFY_EMAIL)
        }
        val user = userProvisioningService.register(newUser, AuthProvider.LOCAL)

        var verificationId: java.util.UUID? = null
        if (authTokenProperties.emailVerification.enabled) {
            val (id, code) = verificationCodeService.createCode(email, VerificationPurpose.VERIFY_EMAIL)
            verificationId = id
            codeDispatcher.sendEmail(email, code, VerificationPurpose.VERIFY_EMAIL)
        }

        return authTokenIssuer.issue(user).copy(verificationId = verificationId)
    }

    /**
     * Authenticate a LOCAL email+password user.
     * Throws BadCredentialsException (401) on invalid credentials via DaoAuthenticationProvider.
     */
    fun login(email: String, rawPassword: String): AuthResponse {
        // Without this the password check is an unlimited oracle: an attacker can try
        // candidates as fast as the server answers.
        val rule = rateLimitProperties.login
        val key = "login:${email.lowercase()}"
        if (rateLimitProperties.enabled && !rateLimiter.tryAcquire(key, rule.maxAttempts, rule.windowSeconds)) {
            throw RateLimitExceededException(
                "Too many login attempts. Try again later.",
                rule.windowSeconds
            )
        }

        authenticationManager.authenticate(
            UsernamePasswordAuthenticationToken.unauthenticated(email, rawPassword)
        )

        // Successful login clears the counter so a legitimate user is not locked out by
        // someone else guessing against their address.
        rateLimiter.reset(key)

        val user = userRepository.findByEmailIgnoreCase(email)
            ?: throw BadCredentialsException("User not found")

        return authTokenIssuer.issue(user)
    }
}
