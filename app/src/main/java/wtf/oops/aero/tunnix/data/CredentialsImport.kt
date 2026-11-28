package wtf.oops.aero.tunnix.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wtf.oops.aero.tunnix.EventLog
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.cloud.GoogleAuth
import wtf.oops.aero.tunnix.core.Adc
import wtf.oops.aero.tunnix.core.AdcProblem
import wtf.oops.aero.tunnix.core.AdcResult
import wtf.oops.aero.tunnix.tunnel.Problem
import wtf.oops.aero.tunnix.tunnel.TunnelException
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Adding an ADC file, picked or pasted: checked locally, then with Google, then stored. */
object CredentialsImport {

    /** What to tell the user, and whether the sign-in was stored. */
    class Outcome(val message: String, val saved: Boolean)

    suspend fun fromUri(context: Context, uri: Uri): Outcome {
        val text = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(uri)?.use(::readLimited)
            } catch (e: Exception) {
                EventLog.warn(TAG, "Reading the picked file failed", e)
                null
            }
        } ?: return Outcome(context.getString(R.string.credentials_read_failed), saved = false)
        return fromText(context, text)
    }

    suspend fun fromText(context: Context, text: String): Outcome {
        val user = when (val parsed = Adc.parse(text)) {
            is AdcResult.Invalid -> return Outcome(context.getString(problemText(parsed.problem)), saved = false)
            is AdcResult.Valid -> parsed.user
        }
        val auth = GoogleAuth(context.app.http)
        val (email, verified) = try {
            val token = auth.refresh(user)
            auth.email(token.value) to true
        } catch (e: TunnelException) {
            // Offline: keep it anyway, connecting will check it. Refused by Google: don't keep it.
            if (e.problem != Problem.NETWORK) return Outcome(e.message.orEmpty(), saved = false)
            null to false
        }
        try {
            withContext(Dispatchers.IO) { context.app.credentials.save(text.trim(), user, email) }
        } catch (e: Exception) {
            EventLog.error(TAG, "Storing the sign-in failed", e)
            return Outcome(context.getString(R.string.credentials_store_failed, e.message.orEmpty()), saved = false)
        }
        EventLog.info(TAG, if (verified) "Added the sign-in for ${email ?: "an account without email scope"}" else "Added an unverified sign-in")
        val message = when {
            !verified -> context.getString(R.string.credentials_saved_offline)
            email != null -> context.getString(R.string.credentials_saved, email)
            else -> context.getString(R.string.credentials_saved_no_email)
        }
        return Outcome(message, saved = true)
    }

    /** At most [MAX_BYTES], so picking a video by mistake can't exhaust memory. */
    private fun readLimited(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < MAX_BYTES) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES - out.size()))
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toByteArray().decodeToString()
    }

    private fun problemText(problem: AdcProblem): Int = when (problem) {
        AdcProblem.NOT_JSON -> R.string.adc_not_json
        AdcProblem.SERVICE_ACCOUNT -> R.string.adc_service_account
        AdcProblem.EXTERNAL_ACCOUNT -> R.string.adc_external_account
        AdcProblem.UNKNOWN_TYPE -> R.string.adc_unknown_type
        AdcProblem.INCOMPLETE -> R.string.adc_incomplete
    }

    private const val TAG = "credentials"

    // An ADC file is well under 1 KB; anything this big is the wrong file.
    private const val MAX_BYTES = 64 * 1024
}
