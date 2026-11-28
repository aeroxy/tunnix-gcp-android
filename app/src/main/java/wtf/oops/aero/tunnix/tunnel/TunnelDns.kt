package wtf.oops.aero.tunnix.tunnel

import wtf.oops.aero.tunnix.core.Networks
import wtf.oops.aero.tunnix.core.Socks5
import wtf.oops.aero.tunnix.core.Target
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * DNS over TCP to a public resolver, through tunnix: the lookup leaves from Cloud Shell, so the
 * phone's own network never sees a name that was meant for the tunnel. Used for the record types
 * fake addresses can't stand in for (TXT, MX, SRV, ...).
 */
class TunnelDns(private val tunnixPort: () -> Int) : DnsUpstream {
    // Bounded both ways: if tunnix stalls, a flood of lookups fails fast instead of piling up threads.
    // Four workers run side by side (a pool with no core threads would run one until the queue
    // filled), and they exit after half a minute idle.
    private val executor = ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(32)) {
        Thread(it, "tunnel-dns").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    override fun query(packet: ByteArray, answer: (ByteArray?) -> Unit) {
        try {
            executor.execute { answer(ask(packet)) }
        } catch (e: RejectedExecutionException) {
            answer(null)
        }
    }

    private fun ask(packet: ByteArray): ByteArray? = try {
        Socket().use { socket ->
            socket.soTimeout = TIMEOUT_MS
            socket.connect(InetSocketAddress(Networks.LOOPBACK, tunnixPort()), TIMEOUT_MS)
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(socket.getOutputStream())
            if (Socks5.connect(input, output, RESOLVER) != Socks5.REP_SUCCEEDED) return@use null
            output.writeShort(packet.size)
            output.write(packet)
            output.flush()
            ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
        }
    } catch (e: IOException) {
        null
    }

    private companion object {
        // Google Public DNS, which Cloud Shell reaches inside Google's own network.
        val RESOLVER = Target.Ip(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)), 53)
        const val TIMEOUT_MS = 10_000
    }
}
