package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeIpPoolTest {
    @Test
    fun sameNameSameAddressAndBack() {
        val pool = FakeIpPool()
        val a = pool.addressFor("youtube.com")
        assertArrayEquals(a, pool.addressFor("youtube.com"))
        assertTrue(a in pool)
        assertEquals("198.18.0.1", Cidr.format(a))
        assertEquals("youtube.com", pool.nameFor(a))
        assertEquals("198.18.0.2", Cidr.format(pool.addressFor("google.com")))
        assertNull(pool.nameFor(requireNotNull(Cidr.parseAddress("198.18.0.99"))))
        assertFalse(requireNotNull(Cidr.parseAddress("8.8.8.8")) in pool)
    }

    @Test
    fun theLeastRecentlyUsedNameGivesItsAddressUp() {
        // A /29 has 8 addresses; 6 are handed out.
        val pool = FakeIpPool(requireNotNull(Cidr.parse("198.18.0.0/29")))
        val names = (1..6).map { "host$it.example" }
        val addresses = names.map { pool.addressFor(it) }
        pool.nameFor(addresses[0]) // host1 is now the most recently used.
        val seventh = pool.addressFor("host7.example")
        assertArrayEquals(addresses[1], seventh)
        assertEquals("host7.example", pool.nameFor(addresses[1]))
        assertEquals("host1.example", pool.nameFor(addresses[0]))
    }
}
