package wtf.oops.aero.tunnix.core

import java.math.BigInteger

/**
 * A block of IPv4 or IPv6 addresses: its first address (host bits always zero) and the number of
 * leading bits, [prefix], that every address in the block shares.
 *
 * Addresses are kept as raw bytes and parsed by hand, so nothing here ever triggers a DNS lookup.
 */
class Cidr private constructor(private val bytes: ByteArray, val prefix: Int) : Comparable<Cidr> {

    val bits: Int get() = bytes.size * 8
    val isIpv6: Boolean get() = bytes.size == 16

    /** The first address, e.g. `192.168.1.0`. */
    val addressText: String get() = format(bytes)

    /** The last address, e.g. `192.168.1.255`. */
    val lastText: String get() = format(toBytes(start + size - BigInteger.ONE, bytes.size))

    /** How many addresses the block holds. */
    val size: BigInteger get() = BigInteger.ONE.shiftLeft(bits - prefix)

    private val start: BigInteger get() = BigInteger(1, bytes)

    fun addressBytes(): ByteArray = bytes.copyOf()

    operator fun contains(raw: ByteArray): Boolean {
        if (raw.size != bytes.size) return false
        val whole = prefix / 8
        for (i in 0 until whole) if (raw[i] != bytes[i]) return false
        val rest = prefix % 8
        if (rest == 0) return true
        val mask = (0xff shl (8 - rest)) and 0xff
        return (raw[whole].toInt() and mask) == (bytes[whole].toInt() and mask)
    }

    operator fun contains(other: Cidr): Boolean =
        other.bytes.size == bytes.size && other.prefix >= prefix && other.bytes in this

    fun overlaps(other: Cidr): Boolean = other in this || this in other

    /** The fewest blocks that cover this one except every address in [excluded]. */
    fun exclude(excluded: Collection<Cidr>): List<Cidr> {
        val relevant = excluded.filter { overlaps(it) }
        if (relevant.isEmpty()) return listOf(this)
        if (relevant.any { this in it }) return emptyList()
        // Some excluded block lies strictly inside this one, so this one can be split.
        val (low, high) = halves()
        return low.exclude(relevant) + high.exclude(relevant)
    }

    /** Each octet (IPv4) or 16-bit group (IPv6), with how many of its bits the prefix fixes. */
    fun segments(): List<Segment> {
        val width = if (isIpv6) 16 else 8
        return (0 until bits / width).map { i ->
            val value = if (isIpv6) {
                ((bytes[2 * i].toInt() and 0xff) shl 8) or (bytes[2 * i + 1].toInt() and 0xff)
            } else {
                bytes[i].toInt() and 0xff
            }
            val fixed = (prefix - i * width).coerceIn(0, width)
            val high = value or ((1 shl (width - fixed)) - 1)
            val text = if (fixed == width) show(value) else "${show(value)}–${show(high)}"
            Segment(text, fixed, width)
        }
    }

    private fun show(value: Int): String = if (isIpv6) value.toString(16) else value.toString()

    /** What sort of addresses these are, for explaining a block to someone who doesn't know. */
    fun kind(): Kind {
        if (prefix == 0) return Kind.EVERYTHING
        val special = if (isIpv6) Networks.SPECIAL_V6 else Networks.SPECIAL_V4
        special.firstOrNull { (block, _) -> this in block }?.let { return it.second }
        if (special.any { (block, _) -> block in this }) return Kind.MIXED
        if (isIpv6 && this !in Networks.GLOBAL_V6) return Kind.RESERVED
        return Kind.PUBLIC
    }

    private fun halves(): Pair<Cidr, Cidr> {
        val high = bytes.copyOf()
        val index = prefix / 8
        high[index] = (high[index].toInt() or (0x80 ushr (prefix % 8))).toByte()
        return Cidr(bytes, prefix + 1) to Cidr(high, prefix + 1)
    }

    override fun compareTo(other: Cidr): Int =
        compareValuesBy(this, other, { it.bytes.size }, { it.start }, { it.prefix })

    override fun equals(other: Any?): Boolean =
        other is Cidr && other.prefix == prefix && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = 31 * bytes.contentHashCode() + prefix

    override fun toString(): String = "$addressText/$prefix"

    data class Segment(val text: String, val fixedBits: Int, val totalBits: Int)

    enum class Kind { EVERYTHING, PRIVATE, CARRIER, LOOPBACK, LINK_LOCAL, MULTICAST, RESERVED, INTERNAL, PUBLIC, MIXED }

    companion object {
        /** The block [raw] belongs to, with its host bits cleared. */
        fun of(raw: ByteArray, prefix: Int): Cidr {
            require(raw.size == 4 || raw.size == 16) { "an address has 4 or 16 bytes, not ${raw.size}" }
            require(prefix in 0..raw.size * 8) { "prefix $prefix is out of range" }
            val masked = ByteArray(raw.size) { i ->
                val keep = (prefix - i * 8).coerceIn(0, 8)
                (raw[i].toInt() and ((0xff shl (8 - keep)) and 0xff)).toByte()
            }
            return Cidr(masked, prefix)
        }

        /**
         * `a.b.c.d/n`, `x:y::/n`, or a bare address (a single-address block). Host bits are
         * cleared, so `192.168.1.7/24` reads as `192.168.1.0/24`. Null when [text] isn't one.
         */
        fun parse(text: String): Cidr? {
            val trimmed = text.trim()
            val slash = trimmed.indexOf('/')
            val raw = parseAddress(if (slash < 0) trimmed else trimmed.substring(0, slash)) ?: return null
            val prefix = if (slash < 0) raw.size * 8 else trimmed.substring(slash + 1).toIntOrNull() ?: return null
            if (prefix !in 0..raw.size * 8) return null
            return of(raw, prefix)
        }

        /** The bytes of a numeric IPv4 or IPv6 address, or null. IPv4-mapped IPv6 is refused. */
        fun parseAddress(text: String): ByteArray? {
            val raw = if (':' in text) parseIpv6(text) else parseIpv4(text)
            if (raw != null && raw.size == 16 && isIpv4Mapped(raw)) return null
            return raw
        }

        fun format(raw: ByteArray): String {
            if (raw.size == 4) return raw.joinToString(".") { (it.toInt() and 0xff).toString() }
            val groups = IntArray(8) { ((raw[2 * it].toInt() and 0xff) shl 8) or (raw[2 * it + 1].toInt() and 0xff) }
            // RFC 5952: the longest run of two or more zero groups (the first one on a tie) becomes "::".
            var bestStart = -1
            var bestLength = 1
            var i = 0
            while (i < 8) {
                if (groups[i] != 0) {
                    i++
                    continue
                }
                var j = i
                while (j < 8 && groups[j] == 0) j++
                if (j - i > bestLength) {
                    bestStart = i
                    bestLength = j - i
                }
                i = j
            }
            val hex = groups.map { it.toString(16) }
            if (bestStart < 0) return hex.joinToString(":")
            return hex.take(bestStart).joinToString(":") + "::" + hex.drop(bestStart + bestLength).joinToString(":")
        }

        private fun parseIpv4(text: String): ByteArray? {
            val parts = text.split('.')
            if (parts.size != 4) return null
            val out = ByteArray(4)
            for ((i, part) in parts.withIndex()) {
                if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
                // Some tools read a leading zero as octal, so "010" is ambiguous: refuse it.
                if (part.length > 1 && part[0] == '0') return null
                val value = part.toInt()
                if (value > 255) return null
                out[i] = value.toByte()
            }
            return out
        }

        private fun parseIpv6(text: String): ByteArray? {
            if ('%' in text) return null
            var groupsText = text
            var ipv4: ByteArray? = null
            val lastColon = text.lastIndexOf(':')
            val tail = text.substring(lastColon + 1)
            if ('.' in tail) {
                ipv4 = parseIpv4(tail) ?: return null
                groupsText = text.substring(0, lastColon + 1)
                if (!groupsText.endsWith("::")) groupsText = groupsText.dropLast(1)
            }
            val wanted = if (ipv4 != null) 6 else 8
            val gap = groupsText.indexOf("::")
            if (gap >= 0 && gap != groupsText.lastIndexOf("::")) return null
            val values = if (gap >= 0) {
                val left = hexGroups(groupsText.substring(0, gap)) ?: return null
                val right = hexGroups(groupsText.substring(gap + 2)) ?: return null
                if (left.size + right.size >= wanted) return null
                left + List(wanted - left.size - right.size) { 0 } + right
            } else {
                hexGroups(groupsText)?.takeIf { it.size == wanted } ?: return null
            }
            val out = ByteArray(16)
            values.forEachIndexed { i, value ->
                out[2 * i] = (value shr 8).toByte()
                out[2 * i + 1] = value.toByte()
            }
            ipv4?.copyInto(out, 12)
            return out
        }

        private fun hexGroups(text: String): List<Int>? {
            if (text.isEmpty()) return emptyList()
            return text.split(':').map { group ->
                if (group.isEmpty() || group.length > 4) return null
                if (!group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                group.toInt(16)
            }
        }

        private fun isIpv4Mapped(raw: ByteArray): Boolean =
            (0 until 10).all { raw[it] == 0.toByte() } && raw[10] == 0xff.toByte() && raw[11] == 0xff.toByte()

        private fun toBytes(value: BigInteger, size: Int): ByteArray {
            val magnitude = value.toByteArray()
            val out = ByteArray(size)
            val copy = minOf(size, magnitude.size)
            System.arraycopy(magnitude, magnitude.size - copy, out, size - copy, copy)
            return out
        }
    }
}
