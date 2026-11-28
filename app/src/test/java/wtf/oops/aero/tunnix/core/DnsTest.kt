package wtf.oops.aero.tunnix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class DnsTest {
    /** A standard recursive query for [name], as Android's resolver sends it. */
    private fun query(name: String, type: Int, id: Int = 0x1234): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        name.split('.').forEach { label ->
            out.write(label.length)
            out.write(label.toByteArray())
        }
        out.write(0)
        out.write(byteArrayOf(0, type.toByte(), 0, 1))
        return out.toByteArray()
    }

    @Test
    fun parsesAQuery() {
        val question = Dns.parseQuery(query("WWW.Example.com", Dns.TYPE_AAAA))!!
        assertEquals("www.example.com", question.name)
        assertEquals(Dns.TYPE_AAAA, question.type)
        assertEquals(0x1234, question.id)
    }

    @Test
    fun refusesResponsesAndJunk() {
        val response = query("example.com", Dns.TYPE_A).also { it[2] = 0x81.toByte() }
        assertNull(Dns.parseQuery(response))
        assertNull(Dns.parseQuery(ByteArray(5)))
        assertNull(Dns.parseQuery(query("example.com", Dns.TYPE_A).copyOf(20)))
    }

    @Test
    fun answersWithAddressesItCanReadBack() {
        val packet = query("youtube.com", Dns.TYPE_A)
        val question = Dns.parseQuery(packet)!!
        val fake = requireNotNull(Cidr.parseAddress("198.18.0.7"))
        val reply = Dns.reply(packet, question, listOf(fake), ttl = 30)
        assertEquals(0x12, reply[0].toInt())
        assertEquals(0x34, reply[1].toInt())
        // QR set, RD copied, RA set, no error.
        assertEquals(0x81, reply[2].toInt() and 0xff)
        assertEquals(0x80, reply[3].toInt() and 0xff)
        val answers = Dns.answers(reply)
        assertEquals(1, answers.size)
        assertEquals("198.18.0.7", Cidr.format(answers[0].first))
        assertEquals(30, answers[0].second)
    }

    @Test
    fun emptyAndFailureReplies() {
        val packet = query("youtube.com", Dns.TYPE_HTTPS)
        val question = Dns.parseQuery(packet)!!
        assertEquals(0, Dns.answers(Dns.reply(packet, question)).size)
        val failure = Dns.reply(packet, question, rcode = Dns.RCODE_SERVFAIL)
        assertEquals(Dns.RCODE_SERVFAIL, failure[3].toInt() and 0xf)
    }

    @Test
    fun withIdOnlyChangesTheId() {
        val packet = query("a.com", Dns.TYPE_A)
        val changed = Dns.withId(packet, 0xbeef)
        assertEquals(0xbe, changed[0].toInt() and 0xff)
        assertEquals(0xef, changed[1].toInt() and 0xff)
        assertEquals(packet.drop(2), changed.drop(2))
    }
}
