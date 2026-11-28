package wtf.oops.aero.tunnix.tunnel

import android.net.DnsResolver
import wtf.oops.aero.tunnix.core.Cidr
import wtf.oops.aero.tunnix.core.Dns
import wtf.oops.aero.tunnix.core.FakeIpPool
import wtf.oops.aero.tunnix.core.Route
import wtf.oops.aero.tunnix.core.RoutePolicy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Sends a raw DNS query somewhere real and hands back the raw answer, or null on failure. */
fun interface DnsUpstream {
    fun query(packet: ByteArray, answer: (ByteArray?) -> Unit)
}

/**
 * Answers the DNS queries apps in the VPN send to [wtf.oops.aero.tunnix.core.Networks.DNS_ADDRESS].
 * A name bound for the tunnel gets a fake address (and no IPv6 or HTTPS records, so apps use that
 * address); tunnix's server resolves the real one in Cloud Shell. Every other name is resolved
 * normally through [upstream].
 */
class DnsHandler(
    private val policy: () -> RoutePolicy,
    private val fakeIps: FakeIpPool,
    private val directIps: DirectIpCache,
    private val upstream: DnsUpstream,
) {
    fun handle(query: ByteArray, respond: (ByteArray) -> Unit) {
        val question = Dns.parseQuery(query) ?: return
        val current = policy()
        val route = current.routeName(question.name)
        if (route == Route.TUNNEL && question.qclass == Dns.CLASS_IN) {
            when (question.type) {
                Dns.TYPE_A -> {
                    respond(Dns.reply(query, question, listOf(fakeIps.addressFor(question.name)), ttl = FAKE_TTL))
                    return
                }
                Dns.TYPE_AAAA, Dns.TYPE_HTTPS, Dns.TYPE_SVCB -> {
                    respond(Dns.reply(query, question))
                    return
                }
            }
        }
        val remember = route == Route.DIRECT && current.directAnswersEnterVpn
        upstream.query(query) { answer ->
            if (answer == null) {
                respond(Dns.reply(query, question, rcode = Dns.RCODE_SERVFAIL))
            } else {
                if (remember) Dns.answers(answer).forEach { (address, ttl) -> directIps.add(address, ttl) }
                respond(Dns.withId(answer, question.id))
            }
        }
    }

    companion object {
        /** Short, so apps soon ask again and a changed rule takes effect. */
        const val FAKE_TTL = 30
    }
}

/**
 * Real addresses the DNS handed out for names that go direct. When the VPN captures every address,
 * their connections still arrive at the router, which uses this to send them out directly.
 */
class DirectIpCache(private val now: () -> Long = System::currentTimeMillis) {
    private val until = ConcurrentHashMap<String, Long>()

    fun add(address: ByteArray, ttlSeconds: Int) {
        if (until.size >= MAX_ENTRIES) prune()
        // Apps keep using an address well past its TTL, so remember it for at least ten minutes.
        until[Cidr.format(address)] = now() + ttlSeconds.coerceIn(600, 86_400) * 1000L
    }

    operator fun contains(address: ByteArray): Boolean = (until[Cidr.format(address)] ?: 0) > now()

    private fun prune() {
        val time = now()
        until.entries.removeIf { it.value <= time }
        if (until.size >= MAX_ENTRIES) until.clear()
    }

    private companion object {
        const val MAX_ENTRIES = 20_000
    }
}

/**
 * The phone's own resolver on its real network: the app never routes through its own VPN, so this
 * is the Wi-Fi or mobile network's DNS (and Private DNS, when that is on).
 */
class SystemDns : DnsUpstream {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "dns-answers").apply { isDaemon = true } }

    override fun query(packet: ByteArray, answer: (ByteArray?) -> Unit) {
        try {
            DnsResolver.getInstance().rawQuery(
                null,
                packet,
                DnsResolver.FLAG_EMPTY,
                executor,
                null,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(response: ByteArray, rcode: Int) = answer(response)

                    override fun onError(error: DnsResolver.DnsException) = answer(null)
                },
            )
        } catch (e: RuntimeException) {
            answer(null)
        }
    }
}
