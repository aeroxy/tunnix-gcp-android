package wtf.oops.aero.tunnix.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import wtf.oops.aero.tunnix.tunnel.Problem
import wtf.oops.aero.tunnix.tunnel.TunnelException
import java.io.IOException

/** The few Cloud Shell API v1 calls the app needs; the same ones gcs makes. */
class CloudShellApi(
    private val http: OkHttpClient,
    private val accessToken: suspend () -> String,
    private val quotaProject: String?,
) {
    data class Environment(val state: String, val sshUsername: String, val webHost: String)

    suspend fun environment(): Environment {
        val json = call("GET", ENVIRONMENT)
        return Environment(json.optString("state"), json.optString("sshUsername"), json.optString("webHost"))
    }

    /** Starts Cloud Shell when it is suspended (about half a minute) and waits until it runs. */
    suspend fun ensureRunning(onStarting: () -> Unit): Environment {
        val current = environment()
        if (current.state == "RUNNING" && current.webHost.isNotEmpty()) return current
        onStarting()
        var operation = call("POST", "$ENVIRONMENT:start", JSONObject())
        val finished = withTimeoutOrNull(START_TIMEOUT_MS) {
            while (!operation.optBoolean("done")) {
                delay(1_000)
                operation = call("GET", operation.getString("name"))
            }
            operation
        } ?: throw TunnelException(Problem.CLOUD_SHELL, "Cloud Shell did not start within 5 minutes")
        finished.optJSONObject("error")?.let { throw startError(it) }
        val started = environment()
        if (started.webHost.isEmpty() || started.sshUsername.isEmpty()) {
            throw TunnelException(Problem.CLOUD_SHELL, "Cloud Shell started but reported no host (state ${started.state})")
        }
        return started
    }

    /**
     * A short-lived token (24 hours) for Cloud Shell's tunnels: the SSH WebSocket takes it as a
     * bearer token and the web host as its CloudShellAuthorization cookie.
     */
    suspend fun generateAccessToken(): String =
        call("GET", "$ENVIRONMENT:generateAccessToken").optString("accessToken").ifEmpty {
            throw TunnelException(Problem.CLOUD_SHELL, "The Cloud Shell API returned no access token")
        }

    private suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject {
        val token = accessToken()
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(BASE + path).header("Authorization", "Bearer $token")
            quotaProject?.let { request.header("x-goog-user-project", it) }
            if (method == "POST") request.post((body ?: JSONObject()).toString().toRequestBody(JSON))
            try {
                http.newCall(request.build()).execute().use { response ->
                    val text = response.peekBody(MAX_BODY).string()
                    if (!response.isSuccessful) throw apiError(response.code, text)
                    if (text.isBlank()) JSONObject() else JSONObject(text)
                }
            } catch (e: JSONException) {
                throw TunnelException(Problem.CLOUD_SHELL, "The Cloud Shell API gave an unexpected answer", cause = e)
            } catch (e: IOException) {
                throw TunnelException(Problem.NETWORK, "Can't reach the Cloud Shell API: ${e.message}", cause = e)
            }
        }
    }

    private fun apiError(code: Int, body: String): TunnelException {
        val message = try {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
        } catch (e: JSONException) {
            ""
        }.ifEmpty { body.trim().take(200) }
        return when {
            code == 401 -> TunnelException(
                Problem.CREDENTIALS_REJECTED,
                "Google rejected the sign-in. Import a fresh application_default_credentials.json.",
            )
            code == 403 && quotaProject != null -> TunnelException(
                Problem.QUOTA_PROJECT,
                "Cloud Shell requests are billed to the quota project $quotaProject, which needs the " +
                    "Cloud Shell API enabled ($message)",
            )
            code == 403 && "quota project" in message -> TunnelException(
                Problem.QUOTA_PROJECT,
                "These credentials need a quota project: set one with the Cloud Shell API enabled, or create " +
                    "the file with `gcs auth login` or `gcloud auth login --update-adc`, which need none.",
            )
            else -> TunnelException(Problem.CLOUD_SHELL, "Cloud Shell API error $code: $message")
        }
    }

    /** Explains a failed start like gcloud does, with the link Google sends unverified accounts. */
    private fun startError(status: JSONObject): TunnelException {
        val details = status.optJSONArray("details") ?: JSONArray()
        val items = (0 until details.length()).mapNotNull { details.optJSONObject(it) }
        val unverified = items.any {
            it.optString("@type") == "type.googleapis.com/google.rpc.ErrorInfo" && it.optString("reason") == "ACCOUNT_UNVERIFIED"
        }
        if (!unverified) {
            return TunnelException(Problem.CLOUD_SHELL, "Cloud Shell did not start: ${status.optString("message")}")
        }
        val link = items.firstOrNull { it.optString("@type") == "type.googleapis.com/google.rpc.Help" }
            ?.optJSONArray("links")?.optJSONObject(0)?.optString("url")?.ifEmpty { null }
            ?: "https://shell.cloud.google.com"
        return TunnelException(
            Problem.ACCOUNT_UNVERIFIED,
            "Google wants this account verified before it can use Cloud Shell.",
            link = link,
        )
    }

    private companion object {
        const val BASE = "https://cloudshell.googleapis.com/v1/"
        const val ENVIRONMENT = "users/me/environments/default"
        const val START_TIMEOUT_MS = 5 * 60_000L
        const val MAX_BODY = 256L * 1024
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
