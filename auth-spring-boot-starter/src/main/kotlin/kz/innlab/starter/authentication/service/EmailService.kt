package kz.innlab.starter.authentication.service

/**
 * Delivers a one-time-code email. Declare a bean of this type to use your own provider.
 *
 * The contract, the same for every implementation:
 *  - The starter calls it only through [CodeDispatcher]: after the transaction that issued the
 *    code has committed, outside any transaction, and — in flows that answer alike whether or not
 *    an account exists — off the request thread. The implementation does not defer anything
 *    itself and must not rely on a caller's transaction.
 *  - It may send synchronously and block for the provider's round-trip.
 *  - It may throw. [CodeDispatcher] logs the exception class and carries on: the request still
 *    succeeds, and the user can request another code. Never put the code or the full address into
 *    the exception message you would want logged; the dispatcher logs only the class.
 *
 * [purpose] is a `VerificationPurpose` name (`EMAIL_LOGIN`, `VERIFY_EMAIL`, `FORGOT_PASSWORD`,
 * `CHANGE_EMAIL`, `REAUTH`); `VerificationEmailMessages` turns it into the email's copy.
 */
interface EmailService {
    fun sendCode(to: String, code: String, purpose: String)
}
