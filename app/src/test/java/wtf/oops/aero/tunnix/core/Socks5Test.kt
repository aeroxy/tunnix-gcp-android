package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.net.InetAddress

class Socks5Test {
    private fun stream(bytes: ByteArray) = DataInputStream(ByteArrayInputStream(bytes))

    @Test
    fun targetsRoundTrip() {
        listOf(
            Target.Host("example.com", 443),
            Target.Ip(InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4)), 80),
            Target.Ip(InetAddress.getByAddress(requireNotNull(Cidr.parseAddress("2001:db8::1"))), 8443),
        ).forEach { target ->
            val encoded = Socks5.encodeTarget(target)
            val input = stream(encoded)
            assertEquals(target, Socks5.readTarget(input, input.readUnsignedByte()))
        }
    }

    @Test
    fun encodesANameTheWaySocks5Wants() {
        assertArrayEquals(
            byteArrayOf(3, 5, 'a'.code.toByte(), '.'.code.toByte(), 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 1, 0xbb.toByte()),
            Socks5.encodeTarget(Target.Host("a.com", 443)),
        )
    }

    @Test
    fun udpInTcpFramesRoundTrip() {
        val target = Target.Ip(InetAddress.getByAddress(byteArrayOf(172.toByte(), 19, 0, 2)), 53)
        val payload = byteArrayOf(9, 8, 7)
        val frame = Socks5.encodeDatagram(target, payload)
        // DATLEN 3, HDRLEN = 2 + 1 + (1 + 4 + 2).
        assertEquals(3, frame[1].toInt())
        assertEquals(10, frame[2].toInt())
        val input = stream(frame)
        val datagram = Socks5.readDatagram(input)!!
        assertEquals(target, datagram.target)
        assertArrayEquals(payload, datagram.data)
        assertNull(Socks5.readDatagram(input))
    }

    @Test
    fun aReplyIsTenBytes() {
        assertArrayEquals(byteArrayOf(5, 4, 0, 1, 0, 0, 0, 0, 0, 0), Socks5.reply(Socks5.REP_HOST_UNREACHABLE))
    }
}
