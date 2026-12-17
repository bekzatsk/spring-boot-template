package kz.innlab.starter.shared.util

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** Telegram (bot contacts, Gateway reports) writes E.164 without the '+', sometimes with it. */
class PhoneNumbersTest {

    @Test
    fun `a number without the plus is read as E164`() {
        assertThat(toE164OrNull("77011234567")).isEqualTo("+77011234567")
    }

    @Test
    fun `a number with the plus and surrounding spaces is accepted`() {
        assertThat(toE164OrNull("  +77011234567 ")).isEqualTo("+77011234567")
    }

    @Test
    fun `an invalid or blank number is null rather than an exception`() {
        assertThat(toE164OrNull("12")).isNull()
        assertThat(toE164OrNull("not a phone")).isNull()
        assertThat(toE164OrNull("   ")).isNull()
    }
}
