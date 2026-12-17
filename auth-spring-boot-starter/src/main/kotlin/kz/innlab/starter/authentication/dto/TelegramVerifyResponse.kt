package kz.innlab.starter.authentication.dto

data class TelegramVerifyResponse(
    val verified: Boolean,
    val telegramUserId: Long? = null,
    val telegramUsername: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val error: TelegramVerifyError? = null,
    val attemptsLeft: Int? = null,
    val message: String? = null
) : IssuesAuthTokens {
    // A failed verification issues nothing, whatever the token fields hold.
    override fun accessTokenForCookie(): String? = accessToken.takeIf { verified }
    override fun refreshTokenForCookie(): String? = refreshToken.takeIf { verified }
    override fun withoutTokens(): Any = if (verified) copy(accessToken = null, refreshToken = null) else this
}
