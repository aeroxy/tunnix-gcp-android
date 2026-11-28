package wtf.oops.aero.tunnix.core

import java.util.Locale

enum class Route { TUNNEL, DIRECT }

/** Which apps' traffic enters the VPN. */
enum class AppMode { ALL, ONLY, EXCEPT }

/** Which destinations go through the tunnel. */
enum class DestinationMode { ALL, ONLY, EXCEPT }

/**
 * Decides, for the traffic that entered the VPN, what goes through the tunnel and what goes out
 * directly, and which addresses the VPN has to capture for that.
 *
 * Names are matched through DNS: the app answers queries itself, with a fake address from
 * [Networks.FAKE] for names bound for the tunnel and the real answer otherwise. A connection to a
 * fake address is then known to be for that name, and only the fake block (plus any chosen
 * networks) needs to be routed into the VPN when only some sites use the tunnel.
 */
class RoutePolicy(
    val mode: DestinationMode,
    val hosts: List<HostRule>,
    val networks: List<Cidr>,
    val keepLocalDirect: Boolean,
) {

    fun routeName(name: String): Route {
        val host = name.trimEnd('.').lowercase(Locale.ROOT)
        val listed = hosts.any { it.matches(host) }
        val local = keepLocalDirect && isLocalName(host)
        return decide(listed, local)
    }

    fun routeAddress(raw: ByteArray): Route {
        val listed = networks.any { raw in it }
        val local = keepLocalDirect && (if (raw.size == 4) Networks.LOCAL_V4 else Networks.LOCAL_V6).any { raw in it }
        return decide(listed, local)
    }

    private fun decide(listed: Boolean, local: Boolean): Route = when (mode) {
        DestinationMode.ALL -> if (local) Route.DIRECT else Route.TUNNEL
        DestinationMode.ONLY -> if (listed) Route.TUNNEL else Route.DIRECT
        DestinationMode.EXCEPT -> if (listed || local) Route.DIRECT else Route.TUNNEL
    }

    /**
     * Whether a real address the DNS answered for a direct name can still land in the VPN. When it
     * can, the router must remember those addresses to send their traffic out directly.
     */
    val directAnswersEnterVpn: Boolean get() = mode != DestinationMode.ONLY

    /**
     * Whether a name bound for the tunnel has to be resolved on the phone first, to see if its
     * address falls in an excluded range: a name can't be checked against address ranges otherwise.
     * Only when the person excluded ranges, since the lookup shows the name to the local resolver.
     */
    val resolvesNamesForRanges: Boolean get() = mode == DestinationMode.EXCEPT && networks.isNotEmpty()

    /** The blocks to route into the VPN, both IP versions, with none inside another. */
    fun routes(): List<Cidr> {
        val (v6, v4) = networks.partition { it.isIpv6 }
        val local4 = if (keepLocalDirect) Networks.LOCAL_V4 else emptyList()
        // Keeping local IPv6 direct means routing only what can reach the internet: the same thing
        // in 3 routes instead of the ~130 the exclusion would split ::/0 into.
        val all6 = if (keepLocalDirect) Networks.INTERNET_V6 else listOf(Networks.ALL_V6)
        val routes = when (mode) {
            DestinationMode.ALL -> Networks.ALL_V4.exclude(local4) + all6
            DestinationMode.ONLY -> listOf(Networks.FAKE) + v4 + v6
            DestinationMode.EXCEPT -> Networks.ALL_V4.exclude(v4 + local4) + all6.flatMap { it.exclude(v6) } + Networks.FAKE
        }
        return minimal(routes + Networks.DNS)
    }

    companion object {
        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal", ".localdomain", ".localhost")

        /** Names only the local network can resolve: single labels and the usual private suffixes. */
        fun isLocalName(host: String): Boolean =
            '.' !in host || host == "localhost" || LOCAL_SUFFIXES.any { host.endsWith(it) }

        private fun minimal(blocks: List<Cidr>): List<Cidr> {
            val distinct = blocks.distinct()
            return distinct.filter { block -> distinct.none { it != block && block in it } }.sorted()
        }
    }
}
