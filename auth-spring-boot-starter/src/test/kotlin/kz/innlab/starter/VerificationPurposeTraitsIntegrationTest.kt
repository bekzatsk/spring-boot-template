package kz.innlab.starter

import kz.innlab.starter.authentication.model.IdentifierKind
import kz.innlab.starter.authentication.model.VerificationCode
import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.authentication.repository.VerificationCodeRepository
import kz.innlab.starter.authentication.service.VerificationCodeService
import kz.innlab.starter.shared.ratelimit.RateLimiter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import java.time.Instant

/**
 * Every trait of a purpose — what its identifier is, how long its code lives and how long it is,
 * which dev override and attempt budget apply, where the number it went to is kept — is declared once,
 * on the enum entry. A purpose added without one of them would fall back to some default silently
 * (an email purpose compared case-sensitively is a brute-force bug), so the table below must cover
 * `entries` exactly: a new purpose fails here until its expected traits are written down.
 *
 * Length, lifetime, dev code and attempt budget are read off what the public [VerificationCodeService]
 * issues. The settings groups get distinct values, so a purpose wired to the wrong group shows up.
 */
internal data class ExpectedTraits(
    val identifierKind: IdentifierKind,
    val shortLived: Boolean,
    val codeLength: Int,
    val expirySeconds: Long,
    val maxAttempts: Int,
    val devCode: String,
    val carriesPhone: Boolean
)

// The behaviour before the traits moved onto the enum (ASB-25), purpose by purpose, under the
// properties of the test classes below.
internal val EXPECTED_TRAITS = mapOf(
    VerificationPurpose.FORGOT_PASSWORD to ExpectedTraits(IdentifierKind.EMAIL, false, 6, 900, 3, "111111", false),
    VerificationPurpose.CHANGE_EMAIL to ExpectedTraits(IdentifierKind.USER_ID, false, 6, 900, 3, "111111", false),
    VerificationPurpose.CHANGE_PHONE to ExpectedTraits(IdentifierKind.USER_ID, false, 6, 900, 3, "111111", true),
    VerificationPurpose.VERIFY_EMAIL to ExpectedTraits(IdentifierKind.EMAIL, false, 6, 900, 3, "111111", false),
    VerificationPurpose.EMAIL_LOGIN to ExpectedTraits(IdentifierKind.EMAIL, true, 4, 300, 3, "3333", false),
    VerificationPurpose.PHONE_LOGIN to ExpectedTraits(IdentifierKind.PHONE, true, 4, 300, 3, "2222", true),
    VerificationPurpose.REAUTH to ExpectedTraits(IdentifierKind.USER_ID, false, 6, 900, 3, "111111", false),
    VerificationPurpose.TELEGRAM_LOGIN to ExpectedTraits(IdentifierKind.USER_ID, true, 5, 420, 7, "44444", false)
)

internal fun identifierFor(purpose: VerificationPurpose): String = when (purpose.identifierKind) {
    IdentifierKind.EMAIL -> "traits-${purpose.name.lowercase()}@example.com"
    IdentifierKind.PHONE -> "+77010000001"
    IdentifierKind.USER_ID -> "id-${purpose.name}"
}

abstract class VerificationPurposeTraitsBase {

    @Autowired
    protected lateinit var verificationCodeService: VerificationCodeService

    @Autowired
    protected lateinit var verificationCodeRepository: VerificationCodeRepository

    @Autowired
    private lateinit var rateLimiter: RateLimiter

    @BeforeEach
    fun cleanUp() {
        verificationCodeRepository.deleteAll()
        VerificationPurpose.entries.forEach { rateLimiter.reset("code-send:purpose:$it") }
    }
}

@SpringBootTest(properties = [
    "app.auth.phone.code-length=4",
    "app.auth.email-otp.code-length=4",
    "app.auth.telegram.session-ttl-seconds=420",
    "app.auth.telegram.code-length=5",
    "app.auth.telegram.max-attempts=7",
    "app.auth.verification.dev-code=111111",
    "app.auth.sms.dev-code=2222",
    "app.auth.email-otp.dev-code=3333",
    "app.auth.telegram.dev-code=44444"
])
class VerificationPurposeTraitsIntegrationTest : VerificationPurposeTraitsBase() {

    @Test
    fun `the expectation table covers every purpose`() {
        assertThat(EXPECTED_TRAITS.keys).containsExactlyInAnyOrder(*VerificationPurpose.entries.toTypedArray())
    }

    @Test
    fun `every purpose issues codes with its own dev code, lifetime and attempt budget`() {
        VerificationPurpose.entries.forEach { purpose ->
            val want = EXPECTED_TRAITS.getValue(purpose)
            val before = Instant.now()
            val issued = verificationCodeService.createCode(identifierFor(purpose), purpose)
            val after = Instant.now()
            val record = verificationCodeRepository.findById(issued.verificationId).orElseThrow()

            assertThat(issued.code).describedAs("$purpose dev code").isEqualTo(want.devCode)
            assertThat(record.expiresAt).describedAs("$purpose lifetime")
                .isBetween(before.plusSeconds(want.expirySeconds).minusSeconds(1), after.plusSeconds(want.expirySeconds).plusSeconds(1))
            assertThat(verificationCodeService.attemptsLeft(issued.verificationId))
                .describedAs("$purpose attempt budget").isEqualTo(want.maxAttempts)
        }
    }

    @Test
    fun `every purpose declares its identifier kind, lifetime class and phone source`() {
        VerificationPurpose.entries.forEach { purpose ->
            val want = EXPECTED_TRAITS.getValue(purpose)
            assertThat(purpose.identifierKind).describedAs("$purpose identifierKind").isEqualTo(want.identifierKind)
            assertThat(purpose.shortLived).describedAs("$purpose shortLived").isEqualTo(want.shortLived)
            assertThat(purpose.carriesPhone).describedAs("$purpose carriesPhone").isEqualTo(want.carriesPhone)
        }
    }

    @Test
    fun `email identifiers are redeemed whatever their case, others only exactly`() {
        VerificationPurpose.entries.forEach { purpose ->
            val identifier = identifierFor(purpose)
            val variant = "  ${identifier.uppercase()} "
            val issued = verificationCodeService.createCode(variant, purpose)
            val want = EXPECTED_TRAITS.getValue(purpose)
            val redeemed = runCatching {
                verificationCodeService.verifyCode(issued.verificationId, identifier, purpose, want.devCode)
            }
            assertThat(redeemed.isSuccess).describedAs("$purpose redeemed with another case")
                .isEqualTo(want.identifierKind == IdentifierKind.EMAIL)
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
}

/** Without dev codes the code is random, so its length is the configured one, not the override's. */
@SpringBootTest(properties = [
    "app.auth.phone.code-length=4",
    "app.auth.email-otp.code-length=4",
    "app.auth.telegram.session-ttl-seconds=420",
    "app.auth.telegram.code-length=5",
    "app.auth.telegram.max-attempts=7"
])
// Same settings as VerificationPurposeTraitsIntegrationTest, without the dev codes.
class VerificationPurposeCodeLengthIntegrationTest : VerificationPurposeTraitsBase() {

    @Test
    fun `every purpose issues random codes of its own length`() {
        VerificationPurpose.entries.forEach { purpose ->
            val want = EXPECTED_TRAITS.getValue(purpose)
            val code = verificationCodeService.createCode(identifierFor(purpose), purpose).code
            assertThat(code).describedAs("$purpose code length").hasSize(want.codeLength).containsOnlyDigits()
        }
    }
}
