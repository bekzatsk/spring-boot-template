package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.model.IdentifierKind
import kz.innlab.starter.authentication.model.VerificationCode
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.config.TelegramAuthProperties
import kz.innlab.starter.config.VerificationProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * Every trait of a purpose — what its identifier is, how long its code lives, how long the code is,
 * which dev override and attempt limit apply, where the number it went to is kept — is declared once,
 * on the enum entry. A purpose added without one of them would fall back to some default silently
 * (an email purpose compared case-sensitively is a brute-force bug), so the table below must cover
 * `entries` exactly: a new purpose fails here until its expected traits are written down.
 */
class PurposePoliciesTest {

    private data class Expected(
        val identifierKind: IdentifierKind,
        val shortLived: Boolean,
        val codeLength: Int,
        val expirySeconds: Long,
        val maxAttempts: Int,
        val devCode: String,
        val carriesPhone: Boolean
    )

    // Distinct values per settings group, so a purpose wired to the wrong group shows up.
    private val verificationProperties = VerificationProperties(
        verification = VerificationProperties.Channel(devCode = "111111"),
        sms = VerificationProperties.Channel(devCode = "2222"),
        phone = VerificationProperties.OtpChannel(codeLength = 4),
        emailOtp = VerificationProperties.EmailOtpChannel(codeLength = 6, devCode = "333333")
    )
    private val telegramProperties = TelegramAuthProperties(
        sessionTtlSeconds = 420, codeLength = 5, maxAttempts = 7, devCode = "44444"
    )
    private val policies = PurposePolicies(verificationProperties, telegramProperties)

    // The behaviour before the traits moved onto the enum (ASB-25), purpose by purpose.
    private val expected = mapOf(
        VerificationPurpose.FORGOT_PASSWORD to Expected(IdentifierKind.EMAIL, false, 6, 900, 3, "111111", false),
        VerificationPurpose.CHANGE_EMAIL to Expected(IdentifierKind.USER_ID, false, 6, 900, 3, "111111", false),
        VerificationPurpose.CHANGE_PHONE to Expected(IdentifierKind.USER_ID, false, 6, 900, 3, "111111", true),
        VerificationPurpose.VERIFY_EMAIL to Expected(IdentifierKind.EMAIL, false, 6, 900, 3, "111111", false),
        VerificationPurpose.EMAIL_LOGIN to Expected(IdentifierKind.EMAIL, true, 6, 300, 3, "333333", false),
        VerificationPurpose.PHONE_LOGIN to Expected(IdentifierKind.PHONE, true, 4, 300, 3, "2222", true),
        VerificationPurpose.REAUTH to Expected(IdentifierKind.USER_ID, false, 6, 900, 3, "111111", false),
        VerificationPurpose.TELEGRAM_LOGIN to Expected(IdentifierKind.USER_ID, true, 5, 420, 7, "44444", false)
    )

    @Test
    fun `the expectation table covers every purpose`() {
        assertThat(expected.keys).containsExactlyInAnyOrder(*VerificationPurpose.entries.toTypedArray())
    }

    @Test
    fun `every purpose declares all its traits`() {
        VerificationPurpose.entries.forEach { purpose ->
            val want = expected.getValue(purpose)
            val policy = policies.of(purpose)
            assertThat(purpose.identifierKind).describedAs("$purpose identifierKind").isEqualTo(want.identifierKind)
            assertThat(purpose.shortLived).describedAs("$purpose shortLived").isEqualTo(want.shortLived)
            assertThat(purpose.carriesPhone).describedAs("$purpose carriesPhone").isEqualTo(want.carriesPhone)
            assertThat(policy.codeLength).describedAs("$purpose codeLength").isEqualTo(want.codeLength)
            assertThat(policy.expirySeconds).describedAs("$purpose expirySeconds").isEqualTo(want.expirySeconds)
            assertThat(policy.maxAttempts).describedAs("$purpose maxAttempts").isEqualTo(want.maxAttempts)
            assertThat(policy.devCode).describedAs("$purpose devCode").isEqualTo(want.devCode)
        }
    }

    @Test
    fun `phoneFrom reads the number the code went to`() {
        fun record(purpose: VerificationPurpose, identifier: String, newValue: String?) = VerificationCode(
            identifier = identifier, purpose = purpose, codeHash = "x",
            expiresAt = Instant.now(), newValue = newValue
        )

        assertThat(VerificationPurpose.PHONE_LOGIN.phoneFrom(record(VerificationPurpose.PHONE_LOGIN, "+77010000001", null)))
            .isEqualTo("+77010000001")
        assertThat(VerificationPurpose.CHANGE_PHONE.phoneFrom(record(VerificationPurpose.CHANGE_PHONE, "user-id", "+77010000002")))
            .isEqualTo("+77010000002")
        VerificationPurpose.entries.filterNot { it.carriesPhone }.forEach { purpose ->
            assertThat(purpose.phoneFrom(record(purpose, "+77010000003", "+77010000004")))
                .describedAs("$purpose phoneFrom").isNull()
        }
    }

    @Test
    fun `email identifiers are compared without case, others exactly`() {
        assertThat(IdentifierKind.EMAIL.normalize("  Victim@Example.COM ")).isEqualTo("victim@example.com")
        assertThat(IdentifierKind.PHONE.normalize("+77010000001")).isEqualTo("+77010000001")
        assertThat(IdentifierKind.USER_ID.normalize("ABC-def")).isEqualTo("ABC-def")
    }
}
