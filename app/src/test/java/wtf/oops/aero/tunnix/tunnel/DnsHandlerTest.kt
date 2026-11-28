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
    private val askedLocally = mutableListOf<String>()
    private val askedThroughTunnel = mutableListOf<String>()
    private val realAddress = requireNotNull(Cidr.parseAddress("93.184.216.34"))
    private val officeAddress = requireNotNull(Cidr.parseAddress("10.1.2.3"))

    /** The phone's resolver: intranet names are in the office network, everything else is public. */
    private val local = DnsUpstream { packet, answer ->
        val question = Dns.parseQuery(packet)!!
        askedLocally += question.name
        val address = if (question.name.endsWith("intranet.example")) officeAddress else realAddress
        answer(Dns.reply(packet, question, listOf(address), ttl = 300))
    }

    private val tunnel = DnsUpstream { packet, answer ->
        val question = Dns.parseQuery(packet)!!
        askedThroughTunnel += question.name
        answer(Dns.reply(packet, question))
    }

    private fun handler(mode: DestinationMode, networks: List<Cidr> = emptyList()) =
        DnsHandler({ RoutePolicy(mode, listOf(youtube), networks, true) }, fakeIps, directIps, local, tunnel)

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
        assertTrue(askedLocally.isEmpty())
    }

    @Test
    fun otherRecordTypesOfTunnelNamesStayInTheTunnel() {
        val txt = 16
        ask(handler(DestinationMode.ONLY), "youtube.com", txt)
        assertEquals(listOf("youtube.com"), askedThroughTunnel)
        assertTrue(askedLocally.isEmpty())
    }

    @Test
    fun otherNamesAreResolvedForReal() {
        val handler = handler(DestinationMode.ONLY)
        val answers = Dns.answers(ask(handler, "example.com")!!)
        assertEquals(listOf("example.com"), askedLocally)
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
        // Without excluded ranges, tunnel-bound names never reach the phone's resolver.
        assertEquals(listOf("youtube.com"), askedLocally)
    }

    @Test
    fun aNameInAnExcludedRangeGetsItsRealAddress() {
        val handler = handler(DestinationMode.EXCEPT, listOf(requireNotNull(Cidr.parse("10.0.0.0/8"))))
        val intranet = Dns.answers(ask(handler, "wiki.intranet.example")!!)
        assertEquals("10.1.2.3", Cidr.format(intranet[0].first))
        assertTrue(officeAddress in directIps)
        // A name outside the excluded ranges still gets a fake address, for the tunnel.
        assertTrue(Dns.answers(ask(handler, "example.com")!!)[0].first in fakeIps)
    }

    @Test
    fun onlyTheExcludedAddressesOfAMixedAnswerGoDirect() {
        val publicAddress = requireNotNull(Cidr.parseAddress("8.8.4.4"))
        val mixed = DnsUpstream { packet, answer ->
            val question = Dns.parseQuery(packet)!!
            answer(Dns.reply(packet, question, listOf(officeAddress, publicAddress), ttl = 300))
        }
        val policy = RoutePolicy(DestinationMode.EXCEPT, emptyList(), listOf(requireNotNull(Cidr.parse("10.0.0.0/8"))), true)
        val handler = DnsHandler({ policy }, fakeIps, directIps, mixed, tunnel)
        assertEquals(2, Dns.answers(ask(handler, "both.example")!!).size)
        assertTrue(officeAddress in directIps)
        assertFalse(publicAddress in directIps)
    }

    @Test
    fun answersToQuestionsAskedBeforeARuleChangeAreNotRemembered() {
        var pending: (() -> Unit)? = null
        val slow = DnsUpstream { packet, answer ->
            val question = Dns.parseQuery(packet)!!
            pending = { answer(Dns.reply(packet, question, listOf(realAddress), ttl = 300)) }
        }
        val handler = DnsHandler({ RoutePolicy(DestinationMode.EXCEPT, listOf(youtube), emptyList(), true) }, fakeIps, directIps, slow, tunnel)
        handler.handle(query("youtube.com", Dns.TYPE_A)) {}
        directIps.clear() // The rules changed while the answer was on its way.
        pending!!()
        assertFalse(realAddress in directIps)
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
        cache.add(realAddress, ttlSeconds = 5)
        cache.clear()
        assertFalse(realAddress in cache)
    }
}
