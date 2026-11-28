package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostRuleTest {
    private fun domain(input: String) = HostRule.fromInput(HostMatch.DOMAIN, input)?.value

    @Test
    fun turnsWhatPeopleTypeIntoAName() {
        assertEquals("youtube.com", domain("https://www.youtube.com/watch?v=abc"))
        assertEquals("youtube.com", domain("  YouTube.COM.  "))
        assertEquals("example.com", domain("*.example.com"))
        assertEquals("example.com", domain("user@example.com:8443/path"))
        assertEquals("bbc.co.uk", domain("www.bbc.co.uk"))
        // "www" alone is the name, not a prefix to drop.
        assertEquals("www.com", domain("www.com"))
        assertEquals("xn--fiqs8s.cn", domain("中国.cn"))
        assertEquals("www.youtube.com", HostRule.fromInput(HostMatch.EXACT, "www.youtube.com")?.value)
    }

    @Test
    fun refusesWhatIsNotAName() {
        listOf("", "   ", "http://", "1.2.3.4", "[2001:db8::1]", "2001:db8::1", "fe80::1", "exa mple.com", "-bad.com", "a..b").forEach {
            assertNull(it, domain(it))
        }
        assertNull(HostRule.fromInput(HostMatch.KEYWORD, "two words"))
    }

    @Test
    fun matching() {
        val site = HostRule(HostMatch.DOMAIN, "youtube.com")
        assertTrue(site.matches("youtube.com"))
        assertTrue(site.matches("m.youtube.com"))
        assertFalse(site.matches("notyoutube.com"))
        assertFalse(site.matches("youtube.com.evil.net"))
        assertTrue(HostRule(HostMatch.EXACT, "a.com").matches("a.com"))
        assertFalse(HostRule(HostMatch.EXACT, "a.com").matches("www.a.com"))
        assertTrue(HostRule(HostMatch.KEYWORD, "google").matches("googleapis.com"))
    }

    @Test
    fun examplesFollowTheRule() {
        val examples = HostRule(HostMatch.DOMAIN, "youtube.com").examples().toMap()
        assertEquals(true, examples["www.youtube.com"])
        assertEquals(false, examples["notyoutube.com"])
    }

    @Test
    fun encodesAndDecodes() {
        HostMatch.entries.forEach { match ->
            val rule = HostRule(match, "example.com")
            assertEquals(rule, HostRule.decode(rule.encode()))
        }
        assertNull(HostRule.decode("regex:.*"))
        // What was saved stays as saved: no second round of "www." trimming on every start.
        val saved = HostRule.fromInput(HostMatch.DOMAIN, "www.www.example.com")!!
        assertEquals("www.example.com", saved.value)
        assertEquals(saved, HostRule.decode(saved.encode()))
    }
}
