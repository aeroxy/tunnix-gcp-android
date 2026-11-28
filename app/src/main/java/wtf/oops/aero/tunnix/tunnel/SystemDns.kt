package wtf.oops.aero.tunnix.tunnel

import android.net.DnsResolver
import java.util.concurrent.Executors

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
