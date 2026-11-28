package wtf.oops.aero.tunnix.core

/**
 * Hands out a stable fake IPv4 address per name from [network] and maps it back. When every
 * address is taken, the least recently used name gives its address up.
 */
class FakeIpPool(private val network: Cidr = Networks.FAKE) {
    init {
        require(!network.isIpv6 && network.prefix <= 30) { "needs an IPv4 block of at least 4 addresses" }
    }

    private val base = toInt(network.addressBytes())

    // The block's first and last address are left out, as a router would.
    private val capacity = network.size.toInt() - 2

    // Access order, so the first entry is always the least recently used name.
    private val offsets = LinkedHashMap<String, Int>(256, 0.75f, true)
    private val names = HashMap<Int, String>()
    private var next = 1

    @Synchronized
    fun addressFor(name: String): ByteArray = toBytes(base + (offsets[name] ?: allocate(name)))

    @Synchronized
    fun nameFor(raw: ByteArray): String? {
        if (raw !in network) return null
        val name = names[toInt(raw) - base] ?: return null
        offsets[name] // Reading counts as a use.
        return name
    }

    operator fun contains(raw: ByteArray): Boolean = raw in network

    private fun allocate(name: String): Int {
        val offset = if (next <= capacity) {
            next++
        } else {
            val eldest = offsets.entries.first()
            offsets.remove(eldest.key)
            names.remove(eldest.value)
            eldest.value
        }
        offsets[name] = offset
        names[offset] = name
        return offset
    }

    private fun toInt(raw: ByteArray): Int =
        raw.fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 0xff) }

    private fun toBytes(value: Int): ByteArray =
        byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
}
