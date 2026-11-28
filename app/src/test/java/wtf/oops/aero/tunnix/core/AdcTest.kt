package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdcTest {
    // The layout gcs and gcloud write; the values are made up.
    private val gcloud = """
        {
          "account": "",
          "client_id": "32555940559.apps.googleusercontent.com",
          "client_secret": "made-up-secret",
          "refresh_token": "1//made-up-refresh-token",
          "type": "authorized_user",
          "universe_domain": "googleapis.com"
        }
    """.trimIndent()

    @Test
    fun readsAnAuthorizedUser() {
        val user = (Adc.parse(gcloud) as AdcResult.Valid).user
        assertEquals("32555940559.apps.googleusercontent.com", user.clientId)
        assertEquals("1//made-up-refresh-token", user.refreshToken)
        assertNull(user.quotaProjectId)
        assertFalse(user.toString().contains("made-up"))
    }

    @Test
    fun readsTheQuotaProject() {
        val withQuota = gcloud.replace("\"account\": \"\",", "\"quota_project_id\": \"my-project\",")
        assertEquals("my-project", (Adc.parse(withQuota) as AdcResult.Valid).user.quotaProjectId)
        val nullQuota = gcloud.replace("\"account\": \"\",", "\"quota_project_id\": null,")
        assertNull((Adc.parse(nullQuota) as AdcResult.Valid).user.quotaProjectId)
    }

    @Test
    fun explainsWhatIsWrong() {
        assertEquals(AdcResult.Invalid(AdcProblem.NOT_JSON), Adc.parse("not json"))
        assertEquals(AdcResult.Invalid(AdcProblem.SERVICE_ACCOUNT), Adc.parse("""{"type": "service_account", "private_key": "x"}"""))
        assertEquals(AdcResult.Invalid(AdcProblem.EXTERNAL_ACCOUNT), Adc.parse("""{"type": "external_account"}"""))
        assertEquals(AdcResult.Invalid(AdcProblem.UNKNOWN_TYPE), Adc.parse("""{"foo": 1}"""))
        assertEquals(AdcResult.Invalid(AdcProblem.INCOMPLETE), Adc.parse(gcloud.replace("refresh_token", "other")))
        assertTrue(Adc.parse("  \n$gcloud\n ") is AdcResult.Valid)
    }
}
