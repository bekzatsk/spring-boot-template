package kz.innlab.starter.config

import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

/**
 * Length bounds of the default `LengthPasswordPolicy`. They apply when a password is set
 * (registration, change, reset, admin create/update), never at login: a password set under an
 * older, lower minimum keeps working.
 */
@Validated
@ConfigurationProperties(prefix = "app.auth.password")
data class PasswordProperties(
    /** Fewest characters a new password may have. */
    @field:Min(1)
    val minLength: Int = 10,
    /** Most characters a new password may have — bounds the cost of hashing a hostile input. */
    val maxLength: Int = 128
) {
    @get:AssertTrue(message = "min-length must not exceed max-length")
    val lengthRangeValid: Boolean
        get() = minLength <= maxLength
}
