package wtf.oops.aero.tunnix.tunnel

import wtf.oops.aero.tunnix.core.Cidr
import wtf.oops.aero.tunnix.core.Dns
import wtf.oops.aero.tunnix.core.FakeIpPool
import wtf.oops.aero.tunnix.core.Route
import wtf.oops.aero.tunnix.core.RoutePolicy

/** Sends a raw DNS query somewhere real and hands back the raw answer, or null on failure. */
fun interface DnsUpstream {
    fun query(packet: ByteArray, answer: (ByteArray?) -> Unit)
}

/**
 * Answers the DNS queries apps in the VPN send to [wtf.oops.aero.tunnix.core.Networks.DNS_ADDRESS].
 *
 * A name bound for the tunnel gets a fake address, and no IPv6 or HTTPS records, so apps connect to
 * that address; tunnix's server resolves the real one in Cloud Shell. Its other record types (TXT,
 * MX, SRV, ...) are looked up through the tunnel too ([tunnel]), so the phone's own network never
 * sees the name. Every other name is resolved normally through [local].
 */
class DnsHandler(
    private val policy: () -> RoutePolicy,
    private val fakeIps: FakeIpPool,
    private val directIps: DirectIpCache,
    private val local: DnsUpstream,
    private val tunnel: DnsUpstream,
) {
    fun handle(query: ByteArray, respond: (ByteArray) -> Unit) {
        val question = Dns.parseQuery(query) ?: return
        // Answers that arrive after the rules changed must not be remembered under the new ones. Read
        // before the policy: the policy changes first and the generation second, so this order can't
        // pair an old policy with a new generation.
        val generation = directIps.generation
        val current = policy()
        if (current.routeName(question.name) == Route.DIRECT) {
            relay(local, query, question, respond) { answer ->
                if (current.directAnswersEnterVpn) remember(answer, generation)
            }
            return
        }
        when (question.type) {
            Dns.TYPE_A, Dns.TYPE_AAAA -> {
                if (!current.resolvesNamesForRanges) {
                    respond(fakeAnswer(query, question))
                    return
                }
                // An excluded address range can only be matched against the real address.
                local.query(query) { answer ->
                    val direct = answer?.let(Dns::answers).orEmpty().filter { (address, _) -> current.routeAddress(address) == Route.DIRECT }
                    if (answer != null && direct.isNotEmpty()) {
                        // Only those addresses go direct; the others in the answer still follow the rules.
                        direct.forEach { (address, ttl) -> directIps.add(address, ttl, generation) }
                        respond(Dns.withId(answer, question.id))
                    } else {
                        respond(fakeAnswer(query, question))
                    }
                }
            }
            Dns.TYPE_HTTPS, Dns.TYPE_SVCB -> respond(Dns.reply(query, question))
            else -> relay(tunnel, query, question, respond) {}
        }
    }

    private fun fakeAnswer(query: ByteArray, question: Dns.Question): ByteArray =
        if (question.type == Dns.TYPE_A && question.qclass == Dns.CLASS_IN) {
            Dns.reply(query, question, listOf(fakeIps.addressFor(question.name)), ttl = FAKE_TTL)
        } else {
            Dns.reply(query, question)
        }

    private fun relay(upstream: DnsUpstream, query: ByteArray, question: Dns.Question, respond: (ByteArray) -> Unit, seen: (ByteArray) -> Unit) {
        upstream.query(query) { answer ->
            if (answer == null) {
                respond(Dns.reply(query, question, rcode = Dns.RCODE_SERVFAIL))
            } else {
                seen(answer)
                respond(Dns.withId(answer, question.id))
            }
        }
    }

    private fun remember(answer: ByteArray, generation: Int) {
        Dns.answers(answer).forEach { (address, ttl) -> directIps.add(address, ttl, generation) }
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
    // Insertion order: when full, the entries added longest ago give way first.
    private val until = LinkedHashMap<String, Long>()

    /** Bumped by [clear]; answers to queries asked before then are not remembered. */
    @Volatile
    var generation = 0
        private set

    @Synchronized
    fun add(address: ByteArray, ttlSeconds: Int, generation: Int = this.generation) {
        if (generation != this.generation) return
        val key = Cidr.format(address)
        until.remove(key)
        // Apps keep using an address well past its TTL, so remember it for at least ten minutes.
        until[key] = now() + ttlSeconds.coerceIn(600, 86_400) * 1000L
        if (until.size > MAX_ENTRIES) {
            val time = now()
            until.entries.removeAll { it.value <= time }
            val iterator = until.entries.iterator()
            while (until.size > MAX_ENTRIES && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
    }

    @Synchronized
    operator fun contains(address: ByteArray): Boolean = (until[Cidr.format(address)] ?: 0) > now()

    /** Forgets everything, for when the rules change. */
    @Synchronized
    fun clear() {
        until.clear()
        generation++
    }

    private companion object {
        const val MAX_ENTRIES = 20_000
    }
}
