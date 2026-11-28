package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class SecretsTest {
    @Test
    fun readsTheCookieExpiry() {
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"exp":1764000000,"sub":"x"}""".toByteArray())
        assertEquals(1764000000L, CloudShellCookie.expiry("header.$payload.signature"))
        assertNull(CloudShellCookie.expiry("not-a-jwt"))
        assertNull(CloudShellCookie.expiry("a.!!!.c"))
        assertEquals("CloudShellAuthorization=Bearer t", CloudShellCookie.header("t"))
    }

    @Test
    fun logLinesLoseTheirSecrets() {
        val lines = listOf(
            "Authorization: Bearer ya29.S3CR3T",
            "Cookie = \"CloudShellAuthorization=Bearer eyJ.S3CR3T.sig; other=1\"",
            "password = \"S3CR3T\"",
            """{"refresh_token": "1//S3CR3T", "client_secret": "S3CR3T"}""",
            "refresh_token=1//S3CR3T&client_id=x",
        )
        lines.map { Redact.secrets(it) }.forEach { assertFalse(it, it.contains("S3CR3T")) }
    }

    @Test
    fun logLinesLoseTerminalColours() {
        assertEquals("INFO started", Redact.logLine("\u001B[32mINFO\u001B[0m started"))
    }
}
