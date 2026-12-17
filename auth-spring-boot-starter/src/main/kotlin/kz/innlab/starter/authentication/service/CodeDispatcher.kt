package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.model.VerificationPurpose
import kz.innlab.starter.config.AsyncConfig
import kz.innlab.starter.shared.transaction.AfterCommitRunner
import kz.innlab.starter.shared.util.maskEmail
import kz.innlab.starter.shared.util.maskPhone
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import java.util.UUID
import java.util.concurrent.Executor

/**
 * The one way the starter hands a one-time code to [EmailService] or [OtpDeliveryService].
 * Callers only say what to send and [Mode]; when it goes out and what a failure does is decided here:
 *
 *  - after the caller's transaction commits ([AfterCommitRunner]), at once when there is none —
 *    the provider call never holds a connection and never fires for a rolled-back request. The
 *    runner already handles a call from inside an after-commit action, so the send is never
 *    deferred twice;
 *  - in [Mode.BACKGROUND], on the starter's bounded executor instead of the request thread, for
 *    flows that answer alike whether or not a code was sent (password reset, verification resend):
 *    mail latency must not tell a real account from a decoy;
 *  - a failure is logged and swallowed. The code is already stored, the user can ask for another
 *    one, and a provider outage must not turn into a 500 — nor into a different answer for a real
 *    account than for a decoy. Only the exception class is logged, and the address masked:
 *    providers echo the recipient (and sometimes the code) in their messages.
 *
 * [EmailService] and [OtpDeliveryService] are therefore called outside any transaction and may
 * block and throw. The one send that bypasses it is the Telegram Gateway's fallback
 * ([OtpDeliveryService.sendCodeAfter]), which reacts to a delivery report rather than to a request.
 */
@Component
class CodeDispatcher(
    private val emailService: EmailService,
    private val otpDeliveryService: OtpDeliveryService,
    private val afterCommitRunner: AfterCommitRunner,
    // Qualified here as well as at the @Bean method: a scan-built instance would otherwise see
    // two Executor beans (this one and Spring's taskScheduler).
    @param:Qualifier(AsyncConfig.STARTER_EXECUTOR) private val executor: Executor
) {

    enum class Mode {
        /** After commit, on the calling thread: the response waits for the provider. */
        AFTER_COMMIT,

        /** After commit, on the starter's executor: the response does not wait. */
        BACKGROUND
    }

    fun sendEmail(to: String, code: String, purpose: VerificationPurpose, mode: Mode = Mode.AFTER_COMMIT) =
        dispatch(mode, "$purpose code email to ${maskEmail(to)}") {
            emailService.sendCode(to, code, purpose.name)
        }

    /** [verificationId] reaches channels that link a later delivery report to the code. */
    fun sendPhone(phoneE164: String, code: String, verificationId: UUID?, mode: Mode = Mode.AFTER_COMMIT) =
        dispatch(mode, "OTP to ${maskPhone(phoneE164)}") {
            otpDeliveryService.sendCode(phoneE164, code, verificationId)
        }

    private fun dispatch(mode: Mode, what: String, send: () -> Unit) {
        val guarded = {
            try {
                send()
            } catch (e: Exception) {
                logger.error("Failed to send {}: {}", what, e.javaClass.name)
            }
        }
        afterCommitRunner.run {
            when (mode) {
                Mode.AFTER_COMMIT -> guarded()
                // The starter's executor never rejects (CallerRunsPolicy); a consumer's replacement
                // may, and that must not reach the caller either.
                Mode.BACKGROUND -> try {
                    executor.execute(guarded)
                } catch (e: Exception) {
                    logger.error("Failed to schedule {}: {}", what, e.javaClass.name)
                }
            }
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(CodeDispatcher::class.java)
    }
}
