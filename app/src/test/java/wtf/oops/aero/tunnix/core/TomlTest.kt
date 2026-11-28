package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TomlTest {
    @Test
    fun stringsRoundTrip() {
        listOf("plain", "with \"quotes\" and \\slashes\\", "tab\tand\u0001control", "日本語", "").forEach { value ->
            assertEquals(value, Toml.stringValue("key = ${Toml.string(value)}", "key"))
        }
    }

    @Test
    fun readsTheFormsAConfigMayHold() {
        assertEquals("abc", Toml.stringValue("password = \"abc\"", "password"))
        assertEquals("abc", Toml.stringValue("  password=\"abc\"   # the shared secret", "password"))
        assertEquals("a\\b", Toml.stringValue("password = 'a\\b'", "password"))
        assertEquals("é", Toml.stringValue("password = \"\\u00e9\"", "password"))
        assertEquals("a \"b\" c", Toml.stringValue("password = \"\"\"a \"b\" c\"\"\"", "password"))
        assertEquals("raw\\n", Toml.stringValue("password = '''raw\\n'''", "password"))
        assertEquals("x\"y", Toml.stringValue("password = \"x\\\"y\"", "password"))
        // Up to two quotes right before the closing three belong to the value.
        assertEquals("abc'", Toml.stringValue("password = '''abc''''", "password"))
        assertEquals("abc\"\"", Toml.stringValue("password = \"\"\"abc\"\"\"\"\"", "password"))
        assertEquals("abc", Toml.stringValue("password = '''abc''' # comment '''", "password"))
        assertNull(Toml.stringValue("password = 123", "password"))
        assertNull(Toml.stringValue("password = \"unterminated", "password"))
        assertNull(Toml.stringValue("passwords = \"abc\"", "password"))
        assertNull(Toml.stringValue("# password = \"abc\"", "password"))
    }

    @Test
    fun clientConfigCarriesEverythingTunnixNeeds() {
        val config = TunnixConfig.render("https://8080-cs-1.cloudshell.dev/", "pa\"ss", 17890, "CloudShellAuthorization=Bearer x.y.z")
        val lines = config.lines()
        assertEquals("https://8080-cs-1.cloudshell.dev/", lines.firstNotNullOf { Toml.stringValue(it, "server_url") })
        assertEquals("pa\"ss", lines.firstNotNullOf { Toml.stringValue(it, "password") })
        assertEquals("127.0.0.1:17890", lines.firstNotNullOf { Toml.stringValue(it, "local_addr") })
        assertEquals("CloudShellAuthorization=Bearer x.y.z", lines.firstNotNullOf { Toml.stringValue(it, "Cookie") })
    }
}
