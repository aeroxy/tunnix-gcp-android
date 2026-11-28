package wtf.oops.aero.tunnix.core

import org.json.JSONException
import org.json.JSONObject

/** The parts of an `authorized_user` ADC file (application_default_credentials.json) the app uses. */
class AuthorizedUser(
    val clientId: String,
    val clientSecret: String,
    val refreshToken: String,
    val quotaProjectId: String?,
) {
    // Deliberately not a data class: its generated toString would print the secrets.
    override fun toString(): String = "AuthorizedUser(clientId=$clientId)"
}

sealed interface AdcResult {
    data class Valid(val user: AuthorizedUser) : AdcResult

    data class Invalid(val problem: AdcProblem) : AdcResult
}

enum class AdcProblem {
    NOT_JSON,

    /** A service account key: Cloud Shell belongs to a person's account, so it can't open one. */
    SERVICE_ACCOUNT,

    /** Workload identity and other federated credentials, which have no refresh token. */
    EXTERNAL_ACCOUNT,
    UNKNOWN_TYPE,
    INCOMPLETE,
}

object Adc {
    fun parse(text: String): AdcResult {
        val json = try {
            JSONObject(text.trim())
        } catch (e: JSONException) {
            return AdcResult.Invalid(AdcProblem.NOT_JSON)
        }
        when (json.optString("type")) {
            "authorized_user" -> Unit
            "service_account" -> return AdcResult.Invalid(AdcProblem.SERVICE_ACCOUNT)
            "external_account", "external_account_authorized_user", "impersonated_service_account" ->
                return AdcResult.Invalid(AdcProblem.EXTERNAL_ACCOUNT)
            else -> return AdcResult.Invalid(AdcProblem.UNKNOWN_TYPE)
        }
        val clientId = json.text("client_id")
        val clientSecret = json.text("client_secret")
        val refreshToken = json.text("refresh_token")
        if (clientId == null || clientSecret == null || refreshToken == null) {
            return AdcResult.Invalid(AdcProblem.INCOMPLETE)
        }
        return AdcResult.Valid(AuthorizedUser(clientId, clientSecret, refreshToken, json.text("quota_project_id")))
    }

    // optString turns a JSON null into "null", so check for it first.
    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).trim().ifEmpty { null }
}
