package wtf.oops.aero.tunnix.core

import java.util.Base64

/**
 * The cookie Cloud Shell's web host (`https://8080-<host>/`) wants: the same short-lived token the
 * Cloud Shell API's `generateAccessToken` returns, which is also what the browser gets.
 */
object CloudShellCookie {
    fun header(token: String): String = "CloudShellAuthorization=Bearer $token"

    /** When the token (a JWT) expires, in seconds since the epoch, or null when it can't be read. */
    fun expiry(token: String): Long? {
        val parts = token.split('.')
        if (parts.size != 3) return null
        val payload = try {
            String(Base64.getUrlDecoder().decode(parts[1]), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return Regex(""""exp"\s*:\s*(\d+)""").find(payload)?.groupValues?.get(1)?.toLongOrNull()
    }
}
