package wtf.oops.aero.tunnix.core

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress

/** Where a connection or datagram is headed: an address, or a name the far side resolves. */
sealed interface Target {
    val port: Int

    data class Ip(val address: InetAddress, override val port: Int) : Target

    data class Host(val name: String, override val port: Int) : Target
}

/**
 * SOCKS5 (RFC 1928) as hev-socks5-tunnel and tunnix speak it, plus hev's UDP-in-TCP extension:
 * command 5, after which datagrams travel inside the TCP connection as
 * `DATLEN(2) HDRLEN(1) ATYP ADDR PORT DATA`, HDRLEN counting the bytes before DATA.
 */
object Socks5 {
    const val VERSION = 5
    const val CMD_CONNECT = 1
    const val CMD_UDP_IN_TCP = 5
    const val ATYP_IPV4 = 1
    const val ATYP_DOMAIN = 3
    const val ATYP_IPV6 = 4
    const val REP_SUCCEEDED = 0
    const val REP_GENERAL_FAILURE = 1
    const val REP_HOST_UNREACHABLE = 4
    const val REP_CONNECTION_REFUSED = 5
    const val REP_COMMAND_NOT_SUPPORTED = 7

    fun readTarget(input: DataInputStream, atyp: Int): Target = when (atyp) {
        ATYP_IPV4 -> Target.Ip(InetAddress.getByAddress(ByteArray(4).also { input.readFully(it) }), input.readUnsignedShort())
        ATYP_IPV6 -> Target.Ip(InetAddress.getByAddress(ByteArray(16).also { input.readFully(it) }), input.readUnsignedShort())
        ATYP_DOMAIN -> {
            val name = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
            Target.Host(String(name, Charsets.US_ASCII), input.readUnsignedShort())
        }
        else -> throw IOException("unsupported SOCKS5 address type $atyp")
    }

    /** ATYP, address and port, as both requests and UDP-in-TCP frames carry them. */
    fun encodeTarget(target: Target): ByteArray {
        val out = ByteArrayOutputStream()
        when (target) {
            is Target.Ip -> {
                val raw = target.address.address
                out.write(if (raw.size == 4) ATYP_IPV4 else ATYP_IPV6)
                out.write(raw)
            }
            is Target.Host -> {
                val name = target.name.toByteArray(Charsets.US_ASCII)
                require(name.size in 1..255) { "a SOCKS5 name has 1 to 255 bytes" }
                out.write(ATYP_DOMAIN)
                out.write(name.size)
                out.write(name)
            }
        }
        out.write(target.port shr 8)
        out.write(target.port and 0xff)
        return out.toByteArray()
    }

    /** A reply with an all-zero bound address, which neither hev nor tunnix reads. */
    fun reply(code: Int): ByteArray = byteArrayOf(VERSION.toByte(), code.toByte(), 0, ATYP_IPV4.toByte(), 0, 0, 0, 0, 0, 0)

    class Datagram(val target: Target, val data: ByteArray)

    /** The next UDP-in-TCP frame, or null when the stream ends between frames. */
    fun readDatagram(input: DataInputStream): Datagram? {
        val high = input.read()
        if (high < 0) return null
        val length = (high shl 8) or input.readUnsignedByte()
        val headerLength = input.readUnsignedByte()
        val target = readTarget(input, input.readUnsignedByte())
        val read = 3 + encodeTarget(target).size
        if (headerLength < read) throw IOException("UDP-in-TCP header length $headerLength is too short")
        if (headerLength > read) input.readFully(ByteArray(headerLength - read))
        return Datagram(target, ByteArray(length).also { input.readFully(it) })
    }

    fun encodeDatagram(target: Target, data: ByteArray, length: Int = data.size): ByteArray {
        val address = encodeTarget(target)
        val out = ByteArray(3 + address.size + length)
        out[0] = (length shr 8).toByte()
        out[1] = length.toByte()
        out[2] = (3 + address.size).toByte()
        address.copyInto(out, 3)
        data.copyInto(out, 3 + address.size, 0, length)
        return out
    }
}
