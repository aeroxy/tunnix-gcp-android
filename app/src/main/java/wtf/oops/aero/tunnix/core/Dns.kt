package wtf.oops.aero.tunnix.core

import java.io.ByteArrayOutputStream

/** The little of the DNS wire format (RFC 1035) the app needs to answer queries itself. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    const val TYPE_SVCB = 64
    const val TYPE_HTTPS = 65
    const val CLASS_IN = 1
    const val RCODE_SERVFAIL = 2
    private const val HEADER = 12

    /** The first question of a query; [end] is where it ends in the packet. */
    class Question(val id: Int, val flags: Int, val name: String, val type: Int, val qclass: Int, val end: Int)

    /** The question of a standard query, lowercased; null for anything else or a malformed packet. */
    fun parseQuery(packet: ByteArray): Question? {
        if (packet.size < HEADER) return null
        val flags = u16(packet, 2)
        if ((flags and 0x8000) != 0 || ((flags shr 11) and 0xf) != 0) return null
        if (u16(packet, 4) < 1) return null
        val name = StringBuilder()
        var pos = HEADER
        while (true) {
            if (pos >= packet.size) return null
            val length = packet[pos].toInt() and 0xff
            pos++
            if (length == 0) break
            // Also refuses compression pointers (0xc0 and up), which queries don't use.
            if (length > 63 || pos + length > packet.size) return null
            if (name.isNotEmpty()) name.append('.')
            for (i in pos until pos + length) name.append((packet[i].toInt() and 0xff).toChar().lowercaseChar())
            pos += length
            if (name.length > 253) return null
        }
        if (pos + 4 > packet.size) return null
        return Question(u16(packet, 0), flags, name.toString(), u16(packet, pos), u16(packet, pos + 2), pos + 4)
    }

    /**
     * A response to [query] with [addresses] (4 bytes for A, 16 for AAAA) as its answers. With no
     * addresses and rcode 0 it says the name exists but has no records of that type.
     */
    fun reply(query: ByteArray, question: Question, addresses: List<ByteArray> = emptyList(), ttl: Int = 0, rcode: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, question.id)
        // QR (a response), the client's RD, RA, and the result code.
        writeU16(out, 0x8000 or (question.flags and 0x0100) or 0x0080 or (rcode and 0xf))
        writeU16(out, 1)
        writeU16(out, addresses.size)
        writeU16(out, 0)
        writeU16(out, 0)
        out.write(query, HEADER, question.end - HEADER)
        for (address in addresses) {
            writeU16(out, 0xc000 or HEADER) // The name, as a pointer to the question's.
            writeU16(out, if (address.size == 4) TYPE_A else TYPE_AAAA)
            writeU16(out, CLASS_IN)
            writeU16(out, ttl ushr 16)
            writeU16(out, ttl and 0xffff)
            writeU16(out, address.size)
            out.write(address)
        }
        return out.toByteArray()
    }

    /** The A and AAAA records among a response's answers, each with its TTL in seconds. */
    fun answers(response: ByteArray): List<Pair<ByteArray, Int>> {
        if (response.size < HEADER) return emptyList()
        var pos = HEADER
        repeat(u16(response, 4)) {
            pos = skipName(response, pos) ?: return emptyList()
            pos += 4
        }
        val out = ArrayList<Pair<ByteArray, Int>>()
        repeat(u16(response, 6)) {
            pos = skipName(response, pos) ?: return out
            if (pos + 10 > response.size) return out
            val type = u16(response, pos)
            val ttl = ((u16(response, pos + 4).toLong() shl 16) or u16(response, pos + 6).toLong())
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val length = u16(response, pos + 8)
            pos += 10
            if (pos + length > response.size) return out
            if ((type == TYPE_A && length == 4) || (type == TYPE_AAAA && length == 16)) {
                out += response.copyOfRange(pos, pos + length) to ttl
            }
            pos += length
        }
        return out
    }

    /** [response] with its ID set to [id], for relaying an upstream answer to whoever asked. */
    fun withId(response: ByteArray, id: Int): ByteArray = response.copyOf().also {
        if (it.size >= 2) {
            it[0] = (id shr 8).toByte()
            it[1] = id.toByte()
        }
    }

    private fun skipName(packet: ByteArray, start: Int): Int? {
        var pos = start
        while (pos < packet.size) {
            val length = packet[pos].toInt() and 0xff
            when {
                length == 0 -> return pos + 1
                (length and 0xc0) == 0xc0 -> return if (pos + 2 <= packet.size) pos + 2 else null
                length > 63 -> return null
                else -> pos += 1 + length
            }
        }
        return null
    }

    private fun u16(packet: ByteArray, at: Int): Int =
        ((packet[at].toInt() and 0xff) shl 8) or (packet[at + 1].toInt() and 0xff)

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 8) and 0xff)
        out.write(value and 0xff)
    }
}
