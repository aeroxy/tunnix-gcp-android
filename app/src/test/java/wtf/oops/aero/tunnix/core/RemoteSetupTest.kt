package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

class RemoteSetupTest {
    // Unit tests run from the module directory.
    private val template = File("src/main/assets/cloudshell-setup.sh").readText()
    private val awkward = "it's \"quoted\" \$(rm -rf ~) `x` \\ ;&|"
    private val sha = "f9d266d227e1c7a9f9b8bd3d6a3eeedba9d09e7282f8c1a7ca93a4887c09972a"

    @Test
    fun fillsEveryPlaceholderAndNeverHoldsThePasswordInTheClear() {
        val script = RemoteSetup.render(template, "0.5.0", sha, awkward)
        assertTrue(script.contains("want='0.5.0'"))
        assertTrue(script.contains("want_sha256='$sha'"))
        assertFalse(script.contains(awkward))
        assertFalse(script.contains(RemoteSetup.DEFAULT_PASSWORD))
        assertFalse(Regex("@[A-Z0-9_]+@").containsMatchIn(script))
    }

    @Test
    fun withoutACustomPasswordTheServersOwnIsKept() {
        val script = RemoteSetup.render(template, "0.5.0", sha, null)
        assertTrue(script.contains("custom_line_b64=''"))
    }

    @Test
    fun theReportCarriesThePasswordBack() {
        val line = RemoteSetup.passwordLine(awkward)
        val report = "TUNNIX_APP_SERVER_PASSWORD_LINE=" + Base64.getEncoder().encodeToString(line.toByteArray())
        assertTrue(RemoteSetup.isReport(report))
        assertEquals(awkward, RemoteSetup.passwordFrom(report))
        assertNull(RemoteSetup.passwordFrom("server 0.5.0 already running"))
        assertNull(RemoteSetup.passwordFrom("TUNNIX_APP_SERVER_PASSWORD_LINE=***"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAnOddChecksum() {
        RemoteSetup.render(template, "0.5.0", "not-a-checksum", null)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAnOddVersion() {
        RemoteSetup.render(template, "0.5.0; reboot", sha, null)
    }

    @Test
    fun theScriptIsValidBash() {
        val bash = File("/bin/bash")
        assumeTrue(bash.canExecute())
        val script = File.createTempFile("setup", ".sh").apply {
            writeText(RemoteSetup.render(template, "0.5.0", sha, awkward))
            deleteOnExit()
        }
        val check = ProcessBuilder(bash.path, "-n", script.path).redirectErrorStream(true).start()
        assertTrue(check.waitFor(10, TimeUnit.SECONDS))
        assertEquals(check.inputStream.bufferedReader().readText(), 0, check.exitValue())
    }
}
