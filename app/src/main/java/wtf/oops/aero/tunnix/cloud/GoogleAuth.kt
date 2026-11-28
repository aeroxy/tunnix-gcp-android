package wtf.oops.aero.tunnix.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import wtf.oops.aero.tunnix.core.AuthorizedUser
import wtf.oops.aero.tunnix.tunnel.Problem
import wtf.oops.aero.tunnix.tunnel.TunnelException
import java.io.IOException

/** Google sign-in from an ADC file: refresh-token grants, the same as gcloud and gcs make. */
class GoogleAuth(private val http: OkHttpClient) {

    class Token(val value: String, val expiresAtMillis: Long)

    suspend fun refresh(user: AuthorizedUser): Token = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", user.clientId)
            .add("client_secret", user.clientSecret)
            .add("refresh_token", user.refreshToken)
            .build()
        val request = Request.Builder().url(TOKEN_URL).post(form).build()
        try {
            http.newCall(request).execute().use { response ->
                val body = response.peekBody(MAX_BODY).string()
                if (!response.isSuccessful) throw refreshError(response.code, body)
                val json = JSONObject(body)
                val lifetime = json.optLong("expires_in", 3600L)
                Token(json.getString("access_token"), System.currentTimeMillis() + lifetime * 1000)
            }
        } catch (e: JSONException) {
            throw TunnelException(Problem.NETWORK, "Google's sign-in service gave an unexpected answer", cause = e)
        } catch (e: IOException) {
            throw TunnelException(Problem.NETWORK, "Can't reach Google to sign in: ${e.message}", cause = e)
        }
    }

    /** The account's email, when the sign-in has the scope to tell it; null otherwise. */
    suspend fun email(accessToken: String): String? = withContext(Dispatchers.IO) {
        val url = TOKENINFO_URL.toHttpUrl().newBuilder().addQueryParameter("access_token", accessToken).build()
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use null
                JSONObject(response.peekBody(MAX_BODY).string()).optString("email").ifEmpty { null }
            }
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        }
    }

    private fun refreshError(code: Int, body: String): TunnelException {
        val error = try {
            JSONObject(body).optString("error")
        } catch (e: JSONException) {
            ""
        }
        return when {
            error == "invalid_grant" -> TunnelException(
                Problem.CREDENTIALS_REJECTED,
                "Google no longer accepts this sign-in (it was revoked, expired, or replaced). " +
                    "Create a new application_default_credentials.json and import it again.",
            )
            error == "invalid_client" || error == "unauthorized_client" -> TunnelException(
                Problem.CREDENTIALS_REJECTED,
                "Google doesn't accept the client in this credentials file ($error).",
            )
            code >= 500 -> TunnelException(Problem.NETWORK, "Google's sign-in service failed (HTTP $code)")
            else -> TunnelException(
                Problem.CREDENTIALS_REJECTED,
                "Google refused the sign-in (HTTP $code${if (error.isEmpty()) "" else ", $error"})",
            )
        }
    }

    private companion object {
        const val TOKEN_URL = "https://oauth2.googleapis.com/token"
        const val TOKENINFO_URL = "https://oauth2.googleapis.com/tokeninfo"
        const val MAX_BODY = 64L * 1024
    }
}

/** Access tokens for one sign-in, refreshed a minute before they expire. */
class AccessTokens(private val auth: GoogleAuth, private val user: AuthorizedUser) {
    private val mutex = Mutex()
    private var token: GoogleAuth.Token? = null

    suspend fun get(): String = mutex.withLock {
        val current = token
        if (current != null && current.expiresAtMillis - System.currentTimeMillis() > 60_000) return@withLock current.value
        auth.refresh(user).also { token = it }.value
    }
}
