package kz.innlab.starter.authentication.model

import java.util.Locale

/**
 * What the identifier of a verification code is. The cooldown, the guessing budget and the code row
 * are all keyed on the identifier as [normalize] returns it.
 */
enum class IdentifierKind {
    /**
     * An email address, compared without case: keying on the raw input gave every case variant of an
     * address (VICTIM@x, Victim@x, ...) its own code and its own budget — unlimited guessing at one
     * request a minute.
     */
    EMAIL {
        override fun normalize(identifier: String): String = identifier.trim().lowercase(Locale.ROOT)
    },

    /** An E.164 phone number, already normalized by the caller; compared exactly. */
    PHONE,

    /** An opaque id — the account's UUID, or the Telegram user id; compared exactly. */
    USER_ID;

    open fun normalize(identifier: String): String = identifier
}
