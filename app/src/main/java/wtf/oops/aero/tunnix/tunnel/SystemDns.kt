package wtf.oops.aero.tunnix.tunnel

import android.net.DnsResolver
import wtf.oops.aero.tunnix.EventLog
import java.util.concurrent.Executors

/**
 * The phone's own resolver on its real network: the app never routes through its own VPN, so this
 * is the Wi-Fi or mobile network's DNS (and Private DNS, when that is on).
 */
class SystemDns : DnsUpstream {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "dns-answers").apply { isDaemon = true } }

    @Volatile
    private var lastLogged = 0L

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

                    override fun onError(error: DnsResolver.DnsException) {
                        logFailure("error ${error.code}")
                        answer(null)
                    }
                },
            )
        } catch (e: RuntimeException) {
            logFailure(e.javaClass.simpleName)
            answer(null)
        }
    }

    /** At most every half minute, and never the name asked for. */
    private fun logFailure(what: String) {
        val now = System.currentTimeMillis()
        if (now - lastLogged < 30_000) return
        lastLogged = now
        EventLog.warn("dns", "The phone's own DNS failed ($what); apps get a lookup failure")
    }
}
