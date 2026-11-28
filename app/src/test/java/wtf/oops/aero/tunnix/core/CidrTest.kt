package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class CidrTest {
    private fun cidr(text: String) = requireNotNull(Cidr.parse(text)) { text }

    private fun ip(text: String) = requireNotNull(Cidr.parseAddress(text)) { text }

    @Test
    fun parsesAndClearsHostBits() {
        assertEquals("192.168.1.0/24", cidr("192.168.1.77/24").toString())
        assertEquals("10.0.0.1/32", cidr("10.0.0.1").toString())
        assertEquals("2001:db8::/32", cidr("2001:0db8:85a3::8a2e:370:7334/32").toString())
        assertEquals("::1/128", cidr("::1").toString())
    }

    @Test
    fun refusesWhatIsNotANumericAddress() {
        listOf(
            "", "1.2.3", "1.2.3.4.5", "256.1.1.1", "01.2.3.4", "1.2.3.4/33", "1.2.3.4/-1", "example.com",
            "1::2::3", ":::", "12345::", "fe80::1%wlan0", "::ffff:1.2.3.4", "2001:db8::/129", "g::1",
        ).forEach { assertNull(it, Cidr.parse(it)) }
    }

    @Test
    fun parsesIpv6Forms() {
        assertEquals("::", Cidr.format(ip("::")))
        assertEquals("64:ff9b::102:304", Cidr.format(ip("64:ff9b::1.2.3.4")))
        assertEquals("1:2:3:4:5:6:7:8", Cidr.format(ip("1:2:3:4:5:6:7:8")))
        assertEquals("1::8", Cidr.format(ip("1:0:0:0:0:0:0:8")))
        // RFC 5952: the longest zero run is shortened, the first one on a tie, never a single group.
        assertEquals("1:0:2::3", Cidr.format(ip("1:0:2:0:0:0:0:3")))
        assertEquals("1:0:0:2::3", Cidr.format(ip("1:0:0:2:0:0:0:3")))
        assertEquals("1::2:0:0:3:4", Cidr.format(ip("1:0:0:2:0:0:3:4")))
        assertEquals("1:0:1:0:1:0:1:0", Cidr.format(ip("1:0:1:0:1:0:1:0")))
    }

    @Test
    fun containsAndRange() {
        val home = cidr("192.168.1.0/24")
        assertTrue(ip("192.168.1.255") in home)
        assertFalse(ip("192.168.2.0") in home)
        assertFalse(ip("::1") in home)
        assertEquals("192.168.1.255", home.lastText)
        assertEquals(BigInteger.valueOf(256), home.size)
        assertTrue(cidr("10.1.0.0/16") in cidr("10.0.0.0/8"))
        assertFalse(cidr("10.0.0.0/8") in cidr("10.1.0.0/16"))
        assertEquals("10.1.63.255", cidr("10.1.0.0/18").lastText)
    }

    @Test
    fun excludeLeavesEverythingElse() {
        val rest = cidr("0.0.0.0/0").exclude(listOf(cidr("10.0.0.0/8")))
        assertEquals(8, rest.size)
        assertTrue(rest.none { it.overlaps(cidr("10.0.0.0/8")) })
        // Together the pieces cover exactly everything but the excluded block.
        val covered = rest.fold(BigInteger.ZERO) { sum, block -> sum + block.size }
        assertEquals(BigInteger.ONE.shiftLeft(32) - BigInteger.ONE.shiftLeft(24), covered)
        assertTrue(cidr("10.0.0.0/8").exclude(listOf(cidr("0.0.0.0/0"))).isEmpty())
        assertEquals(listOf(cidr("10.0.0.0/8")), cidr("10.0.0.0/8").exclude(listOf(cidr("192.168.0.0/16"))))
    }

    @Test
    fun segmentsShowFixedAndFreeParts() {
        val segments = cidr("10.1.64.0/18").segments()
        assertEquals(listOf("10", "1", "64–127", "0–255"), segments.map { it.text })
        assertEquals(listOf(8, 8, 2, 0), segments.map { it.fixedBits })
        assertEquals(listOf("2001", "db8", "0–ffff"), cidr("2001:db8::/32").segments().take(3).map { it.text })
    }

    @Test
    fun kinds() {
        assertEquals(Cidr.Kind.PRIVATE, cidr("192.168.1.0/24").kind())
        assertEquals(Cidr.Kind.PUBLIC, cidr("8.8.8.0/24").kind())
        assertEquals(Cidr.Kind.MIXED, cidr("192.0.0.0/8").kind())
        assertEquals(Cidr.Kind.EVERYTHING, cidr("0.0.0.0/0").kind())
        assertEquals(Cidr.Kind.INTERNAL, cidr("198.18.5.0/24").kind())
        assertEquals(Cidr.Kind.INTERNAL, cidr("172.19.0.2").kind())
        assertEquals(Cidr.Kind.CARRIER, cidr("100.64.1.0/24").kind())
        assertEquals(Cidr.Kind.LOOPBACK, cidr("::1").kind())
        assertEquals(Cidr.Kind.PRIVATE, cidr("fd00::/8").kind())
        assertEquals(Cidr.Kind.PUBLIC, cidr("2001:db8::/32").kind())
        assertEquals(Cidr.Kind.RESERVED, cidr("4000::/3").kind())
    }
}
