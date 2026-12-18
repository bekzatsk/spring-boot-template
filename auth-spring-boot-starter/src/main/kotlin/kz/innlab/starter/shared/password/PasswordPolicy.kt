package kz.innlab.starter.shared.password

/**
 * The rule a new password must pass. Checked by the starter's services wherever a password is set —
 * registration, change, reset by code, admin create and admin update — before it is hashed and
 * before anything changes; never at login. Lives in `shared` because both `authentication` and
 * `user` call it.
 *
 * The default is [LengthPasswordPolicy] (`app.auth.password.min-length` / `max-length`). Declare a
 * bean of this type to replace it — to add a breached-password list, say; keep a length ceiling in
 * it, since an unbounded input makes hashing expensive.
 */
fun interface PasswordPolicy {

    /**
     * Returns normally when [rawPassword] is acceptable; otherwise throws
     * [PasswordPolicyViolationException], whose message the client receives with HTTP 400.
     */
    fun check(rawPassword: String)
}
