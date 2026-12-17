package kz.innlab.starter.shared.util

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberUtil as LibPhoneNumberUtil

/**
 * Normalizes a phone number to E.164 format.
 * Requires '+' prefix (no default region — eliminates ambiguity).
 * Lives in shared so both the user and authentication modules can depend on it
 * without depending on each other.
 * @throws IllegalArgumentException if phone number is invalid or missing '+' prefix
 */
fun normalizeToE164(rawPhone: String): String {
    if (!rawPhone.startsWith("+")) {
        throw IllegalArgumentException("Phone number must start with '+' country code prefix")
    }
    val util = LibPhoneNumberUtil.getInstance()
    val parsed = try {
        util.parse(rawPhone, null)  // null region since '+' prefix provides country code
    } catch (e: NumberParseException) {
        throw IllegalArgumentException("Invalid phone number: $rawPhone")
    }
    if (!util.isValidNumber(parsed)) {
        throw IllegalArgumentException("Phone number not valid: $rawPhone")
    }
    return util.format(parsed, LibPhoneNumberUtil.PhoneNumberFormat.E164)
}

/**
 * [normalizeToE164] for numbers that may come without the '+': Telegram writes E.164 without it
 * in bot contacts and Gateway reports, and sometimes with it. Null if the number is not valid.
 */
fun toE164OrNull(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { normalizeToE164(if (trimmed.startsWith("+")) trimmed else "+$trimmed") }.getOrNull()
}
