package wtf.oops.aero.tunnix.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import wtf.oops.aero.tunnix.core.Cidr
import wtf.oops.aero.tunnix.core.DestinationMode
import wtf.oops.aero.tunnix.core.Dns
import wtf.oops.aero.tunnix.core.FakeIpPool
import wtf.oops.aero.tunnix.core.HostMatch
import wtf.oops.aero.tunnix.core.HostRule
import wtf.oops.aero.tunnix.core.RoutePolicy
import java.io.ByteArrayOutputStream

class DnsHandlerTest {
    private val youtube = HostRule(HostMatch.DOMAIN, "youtube.com")
    private val fakeIps = FakeIpPool()
    private val directIps = DirectIpCache()
    private val asked = mutableListOf<String>()
    private val realAddress = requireNotNull(Cidr.parseAddress("93.184.216.34"))

    /** Answers every forwarded A query with [realAddress], and records what it was asked. */
    private val upstream = DnsUpstream { packet, answer ->
        val question = Dns.parseQuery(packet)!!
        asked += question.name
        answer(Dns.reply(packet, question, listOf(realAddress), ttl = 300))
    }

    private fun handler(mode: DestinationMode) =
        DnsHandler({ RoutePolicy(mode, listOf(youtube), emptyList(), true) }, fakeIps, directIps, upstream)

    private fun query(name: String, type: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        name.split('.').forEach {
            out.write(it.length)
            out.write(it.toByteArray())
        }
        out.write(byteArrayOf(0, 0, type.toByte(), 0, 1))
        return out.toByteArray()
    }

    private fun ask(handler: DnsHandler, name: String, type: Int = Dns.TYPE_A): ByteArray? {
        var reply: ByteArray? = null
        handler.handle(query(name, type)) { reply = it }
        return reply
    }

    @Test
    fun tunnelNamesGetFakeAddressesAndNoIpv6() {
        val handler = handler(DestinationMode.ONLY)
        val answers = Dns.answers(ask(handler, "www.youtube.com")!!)
        assertEquals(1, answers.size)
        assertTrue(answers[0].first in fakeIps)
        assertEquals("www.youtube.com", fakeIps.nameFor(answers[0].first))
        assertEquals(0, Dns.answers(ask(handler, "www.youtube.com", Dns.TYPE_AAAA)!!).size)
        assertEquals(0, Dns.answers(ask(handler, "www.youtube.com", Dns.TYPE_HTTPS)!!).size)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun otherNamesAreResolvedForReal() {
        val handler = handler(DestinationMode.ONLY)
        val answers = Dns.answers(ask(handler, "example.com")!!)
        assertEquals(listOf("example.com"), asked)
        assertEquals("93.184.216.34", Cidr.format(answers[0].first))
        // Only some sites use the tunnel, so real addresses never enter the VPN: nothing to remember.
        assertFalse(realAddress in directIps)
    }

    @Test
    fun directAnswersAreRememberedWhenEverythingEntersTheVpn() {
        val handler = handler(DestinationMode.EXCEPT)
        ask(handler, "youtube.com")
        assertTrue(realAddress in directIps)
        val fake = Dns.answers(ask(handler, "example.com")!!)[0].first
        assertTrue(fake in fakeIps)
    }

    @Test
    fun malformedQueriesGetNoReply() {
        var replied = false
        handler(DestinationMode.ALL).handle(ByteArray(3)) { replied = true }
        assertFalse(replied)
    }

    @Test
    fun theDirectCacheForgets() {
        var now = 0L
        val cache = DirectIpCache { now }
        cache.add(realAddress, ttlSeconds = 5)
        assertTrue(realAddress in cache)
        now += 599_000
        assertTrue(realAddress in cache) // Kept for at least ten minutes.
        now += 2_000
        assertFalse(realAddress in cache)
    }
}
