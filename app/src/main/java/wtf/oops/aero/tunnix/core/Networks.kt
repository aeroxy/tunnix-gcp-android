package wtf.oops.aero.tunnix.core

import java.net.InetAddress

/** Address blocks the app gives meaning to. */
object Networks {
    /**
     * The fake addresses the app's DNS answers with for names that go through the tunnel, so the
     * VPN can tell which name a connection was for. RFC 2544's benchmarking block: never used on
     * the internet.
     */
    val FAKE = cidr("198.18.0.0/15")

    /**
     * 127.0.0.1, where tunnix and the router listen and hev connects. Not
     * InetAddress.getLoopbackAddress(), which is ::1 on Android.
     */
    val LOOPBACK: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))
    const val LOOPBACK_TEXT = "127.0.0.1"

    /** The VPN interface. The phone's side is .1; the app answers DNS queries sent to .2. */
    const val TUN_ADDRESS = "172.19.0.1"
    const val DNS_ADDRESS = "172.19.0.2"
    val TUN = cidr("172.19.0.0/30")
    val DNS = cidr("$DNS_ADDRESS/32")
    const val TUN_ADDRESS6 = "fdfe:dcba:9876::1"
    val TUN6 = cidr("fdfe:dcba:9876::/126")

    val ALL_V4 = cidr("0.0.0.0/0")
    val ALL_V6 = cidr("::/0")

    /** Every IPv6 address in use on the internet; the rest is local or reserved. */
    val GLOBAL_V6 = cidr("2000::/3")

    /**
     * The IPv6 addresses that can lead to the internet: the global block, plus the NAT64 prefixes
     * (RFC 6052, RFC 8215) through which IPv6-only networks reach IPv4 servers.
     */
    val INTERNET_V6 = listOf(GLOBAL_V6, cidr("64:ff9b::/96"), cidr("64:ff9b:1::/48"))

    /** IPv4 addresses that never lead to the internet, kept off the tunnel by "keep local network direct". */
    val LOCAL_V4 = listOf(
        "0.0.0.0/8", "10.0.0.0/8", "100.64.0.0/10", "127.0.0.0/8", "169.254.0.0/16",
        "172.16.0.0/12", "192.168.0.0/16", "224.0.0.0/4", "240.0.0.0/4",
    ).map(::cidr)

    val LOCAL_V6 = listOf("::1/128", "fc00::/7", "fe80::/10", "ff00::/8").map(::cidr)

    /** For [Cidr.kind]: the first block that contains a network decides its kind. */
    val SPECIAL_V4 = listOf(
        FAKE to Cidr.Kind.INTERNAL,
        TUN to Cidr.Kind.INTERNAL,
        cidr("10.0.0.0/8") to Cidr.Kind.PRIVATE,
        cidr("172.16.0.0/12") to Cidr.Kind.PRIVATE,
        cidr("192.168.0.0/16") to Cidr.Kind.PRIVATE,
        cidr("100.64.0.0/10") to Cidr.Kind.CARRIER,
        cidr("127.0.0.0/8") to Cidr.Kind.LOOPBACK,
        cidr("169.254.0.0/16") to Cidr.Kind.LINK_LOCAL,
        cidr("224.0.0.0/4") to Cidr.Kind.MULTICAST,
        cidr("240.0.0.0/4") to Cidr.Kind.RESERVED,
        cidr("0.0.0.0/8") to Cidr.Kind.RESERVED,
    )

    val SPECIAL_V6 = listOf(
        TUN6 to Cidr.Kind.INTERNAL,
        cidr("::/128") to Cidr.Kind.RESERVED,
        cidr("::1/128") to Cidr.Kind.LOOPBACK,
        cidr("fe80::/10") to Cidr.Kind.LINK_LOCAL,
        cidr("fc00::/7") to Cidr.Kind.PRIVATE,
        cidr("ff00::/8") to Cidr.Kind.MULTICAST,
    )

    private fun cidr(text: String): Cidr = requireNotNull(Cidr.parse(text)) { "bad built-in network $text" }
}
