package wtf.oops.aero.tunnix.core

import java.util.Base64

/**
 * Fills in the setup script (assets/cloudshell-setup.sh) the app runs in Cloud Shell on every
 * connect, and reads the server password it reports back.
 *
 * Password lines travel base64-encoded, so no password can break the script's quoting, and the
 * report is a marked line the app keeps out of its log.
 */
object RemoteSetup {
    /** The Cloud Shell port the server listens on; tunnix-up uses the same one. */
    const val PORT = 8080

    /** The password in tunnix's example config, which a tunnix-up setup keeps unless changed. */
    const val DEFAULT_PASSWORD = "change-this-to-a-strong-password"

    private const val REPORT = "TUNNIX_APP_SERVER_PASSWORD_LINE="
    private val VERSION = Regex("""\d+\.\d+\.\d+""")
    private val SHA256 = Regex("[0-9a-f]{64}")
    private val PLACEHOLDER = Regex("@[A-Z0-9_]+@")

    /**
     * The script for [template]. It installs tunnix [tunnixVersion] when the server has an older one,
     * only if the downloaded release matches [linuxSha256]. With a [customPassword] it makes the
     * server use that password; without one it keeps the server's own, falling back to
     * [DEFAULT_PASSWORD] for a new server.
     */
    fun render(template: String, tunnixVersion: String, linuxSha256: String, customPassword: String?): String {
        require(VERSION.matches(tunnixVersion)) { "unexpected tunnix version $tunnixVersion" }
        require(SHA256.matches(linuxSha256)) { "unexpected tunnix checksum $linuxSha256" }
        val script = template
            .replace("@TUNNIX_VERSION@", tunnixVersion)
            .replace("@TUNNIX_LINUX_SHA256@", linuxSha256)
            .replace("@PORT@", PORT.toString())
            .replace("@CUSTOM_LINE_B64@", customPassword?.let { base64(passwordLine(it)) }.orEmpty())
            .replace("@DEFAULT_LINE_B64@", base64(passwordLine(DEFAULT_PASSWORD)))
            .replace("@REPORT@", REPORT)
        check(!PLACEHOLDER.containsMatchIn(script)) { "the setup script has a placeholder the app doesn't fill" }
        return script
    }

    fun passwordLine(password: String): String = "password = ${Toml.string(password)}"

    /** Whether [line] is the script's report of the server password, which must not be logged. */
    fun isReport(line: String): Boolean = line.startsWith(REPORT)

    /** The password in a report line, or null when the line is not a readable report. */
    fun passwordFrom(line: String): String? {
        if (!isReport(line)) return null
        val decoded = try {
            String(Base64.getDecoder().decode(line.removePrefix(REPORT).trim()), Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return Toml.stringValue(decoded, "password")?.takeIf { it.isNotEmpty() }
    }

    private fun base64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
}
