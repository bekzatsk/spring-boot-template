package kz.innlab.starter.authentication.service

import kz.innlab.starter.authentication.dto.TelegramVerifyError

/**
 * The `message` text of the Telegram login API's answers (`/verify`, `/resend`), shown by the
 * consumer's front end. The bot's own copy is [TelegramBotMessages].
 *
 * Declare a bean of this type to replace the wording or translate it. The `error` code beside the
 * text does not change with it.
 */
interface TelegramAuthMessages {

    fun verifyError(error: TelegramVerifyError): String

    /** A new code went to the bot (`/resend`). */
    fun codeResent(): String
}

/** Kazakh defaults: the text the API answered with before it became replaceable. */
open class DefaultTelegramAuthMessages : TelegramAuthMessages {

    override fun verifyError(error: TelegramVerifyError): String = when (error) {
        TelegramVerifyError.INVALID_SESSION -> "Сессия табылмады."
        TelegramVerifyError.SESSION_EXPIRED -> "Сессия мерзімі өтіп кетті. Жаңадан бастаңыз."
        TelegramVerifyError.ALREADY_VERIFIED -> "Бұл сессия бұрыннан расталған."
        TelegramVerifyError.CODE_NOT_SENT -> "Алдымен Telegram ботқа /start жіберіңіз."
        TelegramVerifyError.INVALID_CODE -> "Код дұрыс емес. Қайтадан енгізіп көріңіз."
        TelegramVerifyError.MAX_ATTEMPTS -> "Әрекеттер саны таусылды. Жаңа код сұраңыз."
    }

    override fun codeResent(): String = "Жаңа код Telegram-ға жіберілді"
}
