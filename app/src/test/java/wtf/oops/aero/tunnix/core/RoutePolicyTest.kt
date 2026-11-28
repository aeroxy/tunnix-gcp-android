package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePolicyTest {
    private val youtube = HostRule(HostMatch.DOMAIN, "youtube.com")
    private val office = requireNotNull(Cidr.parse("203.0.113.0/24"))
    private fun ip(text: String) = requireNotNull(Cidr.parseAddress(text))

    private fun policy(mode: DestinationMode, keepLocal: Boolean = true) =
        RoutePolicy(mode, listOf(youtube), listOf(office), keepLocal)

    @Test
    fun everythingKeepsLocalNamesAndAddressesDirect() {
        val all = policy(DestinationMode.ALL)
        assertEquals(Route.TUNNEL, all.routeName("example.com"))
        assertEquals(Route.DIRECT, all.routeName("printer.local"))
        assertEquals(Route.DIRECT, all.routeName("router"))
        assertEquals(Route.DIRECT, all.routeAddress(ip("192.168.1.1")))
        assertEquals(Route.TUNNEL, all.routeAddress(ip("8.8.8.8")))
        assertEquals(Route.TUNNEL, policy(DestinationMode.ALL, keepLocal = false).routeAddress(ip("192.168.1.1")))
    }

    @Test
    fun onlyChosenDestinationsUseTheTunnel() {
        val only = policy(DestinationMode.ONLY)
        assertEquals(Route.TUNNEL, only.routeName("www.youtube.com."))
        assertEquals(Route.TUNNEL, only.routeName("WWW.YOUTUBE.COM"))
        assertEquals(Route.DIRECT, only.routeName("example.com"))
        assertEquals(Route.TUNNEL, only.routeAddress(ip("203.0.113.9")))
        assertEquals(Route.DIRECT, only.routeAddress(ip("8.8.8.8")))
        assertFalse(only.directAnswersEnterVpn)
    }

    @Test
    fun everythingExceptChosenDestinations() {
        val except = policy(DestinationMode.EXCEPT)
        assertEquals(Route.DIRECT, except.routeName("youtube.com"))
        assertEquals(Route.TUNNEL, except.routeName("example.com"))
        assertEquals(Route.DIRECT, except.routeAddress(ip("203.0.113.9")))
        assertEquals(Route.TUNNEL, except.routeAddress(ip("8.8.8.8")))
        assertTrue(except.directAnswersEnterVpn)
        assertTrue(except.resolvesNamesForRanges)
        assertFalse(RoutePolicy(DestinationMode.EXCEPT, listOf(youtube), emptyList(), true).resolvesNamesForRanges)
    }

    @Test
    fun onlyModeRoutesJustTheFakeBlockTheDnsAndChosenNetworks() {
        val routes = policy(DestinationMode.ONLY).routes().map { it.toString() }
        assertEquals(listOf("172.19.0.2/32", "198.18.0.0/15", "203.0.113.0/24"), routes)
    }

    @Test
    fun everythingRoutesAllButTheLocalNetwork() {
        val routes = policy(DestinationMode.ALL).routes()
        assertTrue(routes.any { ip("8.8.8.8") in it })
        assertTrue(routes.any { ip("198.18.0.1") in it })
        assertTrue(routes.any { ip(Networks.DNS_ADDRESS) in it })
        assertFalse(routes.any { ip("192.168.1.1") in it })
        assertFalse(routes.any { ip("10.1.2.3") in it })
        assertTrue(routes.any { it.toString() == "2000::/3" })
        // IPv6-only networks reach IPv4 servers through NAT64 addresses, outside 2000::/3.
        assertTrue(routes.any { ip("64:ff9b::808:808") in it })
        assertFalse(routes.any { ip("fe80::1") in it })
        // Without the local exception it is just everything (plus nothing nested inside it).
        assertEquals(listOf("0.0.0.0/0", "::/0"), policy(DestinationMode.ALL, keepLocal = false).routes().map { it.toString() })
    }

    @Test
    fun exceptModeLeavesChosenNetworksOutOfTheVpn() {
        val routes = policy(DestinationMode.EXCEPT).routes()
        assertFalse(routes.any { ip("203.0.113.9") in it })
        assertTrue(routes.any { ip("8.8.8.8") in it })
        assertTrue(routes.any { ip("198.18.0.1") in it })
        // No route sits inside another one.
        assertTrue(routes.none { a -> routes.any { b -> a != b && a in b } })
    }
}
