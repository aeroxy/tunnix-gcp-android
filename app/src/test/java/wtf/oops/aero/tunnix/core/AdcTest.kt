package wtf.oops.aero.tunnix.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdcTest {
    /**
     * The fields gcs and gcloud write, with made-up values, plus [extra] (a null value is JSON null).
     * Built at runtime so secret scanners don't mistake the test for a leaked credentials file.
     */
    private fun adc(vararg extra: Pair<String, Any?>): JSONObject = JSONObject()
        .put("account", "")
        .put("client_id", "test-client.apps.googleusercontent.com")
        .put("client_secret", "not-a-secret")
        .put("refresh_token", "not-a-token")
        .put("type", "authorized_user")
        .put("universe_domain", "googleapis.com")
        .apply { extra.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) } }

    @Test
    fun readsAnAuthorizedUser() {
        val user = (Adc.parse(adc().toString(2)) as AdcResult.Valid).user
        assertEquals("test-client.apps.googleusercontent.com", user.clientId)
        assertEquals("not-a-token", user.refreshToken)
        assertNull(user.quotaProjectId)
        assertFalse(user.toString().contains("not-a-"))
    }

    @Test
    fun readsTheQuotaProject() {
        assertEquals("my-project", (Adc.parse(adc("quota_project_id" to "my-project").toString()) as AdcResult.Valid).user.quotaProjectId)
        assertNull((Adc.parse(adc("quota_project_id" to null).toString()) as AdcResult.Valid).user.quotaProjectId)
    }

    @Test
    fun explainsWhatIsWrong() {
        assertEquals(AdcResult.Invalid(AdcProblem.NOT_JSON), Adc.parse("not json"))
        assertEquals(AdcResult.Invalid(AdcProblem.SERVICE_ACCOUNT), Adc.parse(adc("type" to "service_account").toString()))
        assertEquals(AdcResult.Invalid(AdcProblem.EXTERNAL_ACCOUNT), Adc.parse(adc("type" to "external_account").toString()))
        assertEquals(AdcResult.Invalid(AdcProblem.UNKNOWN_TYPE), Adc.parse("""{"foo": 1}"""))
        assertEquals(AdcResult.Invalid(AdcProblem.INCOMPLETE), Adc.parse(adc().apply { remove("refresh_token") }.toString()))
        assertTrue(Adc.parse("  \n${adc()}\n ") is AdcResult.Valid)
    }
}
