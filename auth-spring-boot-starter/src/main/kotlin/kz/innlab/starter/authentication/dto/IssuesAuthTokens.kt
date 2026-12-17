package kz.innlab.starter.authentication.dto

/**
 * A response body that hands out tokens. In cookie mode `AuthResponseCookieAdvice` moves them
 * into cookies for every controller's response that implements this, the starter's and a
 * consumer's alike, instead of recognizing a fixed list of DTO classes.
 *
 * Functions, not properties: Jackson would serialize a property into the JSON body.
 */
interface IssuesAuthTokens {

    /** The access token to set as a cookie, or null/blank when this response issues none. */
    fun accessTokenForCookie(): String?

    /** The refresh token to set as a cookie, or null/blank when this response issues none. */
    fun refreshTokenForCookie(): String?

    /** The body to send when cookie mode keeps tokens out of response bodies. */
    fun withoutTokens(): Any
}
