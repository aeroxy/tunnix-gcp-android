package wtf.oops.aero.tunnix.tunnel

import hev.htproxy.TProxyService
import wtf.oops.aero.tunnix.core.Networks
import java.io.File

/**
 * hev-socks5-tunnel: reads the VPN interface's packets and hands every TCP connection and UDP flow
 * to a SOCKS5 server, here the app's [Router]. It runs on its own native thread.
 */
object Hev {
    /** [username] and [password] log hev in to the router; they are hex, so they need no quoting. */
    fun config(socksPort: Int, username: String, password: String, ipv6: Boolean, mtu: Int, logFile: File): String = buildString {
        appendLine("tunnel:")
        appendLine("  mtu: $mtu")
        appendLine("  ipv4: ${Networks.TUN_ADDRESS}")
        if (ipv6) appendLine("  ipv6: '${Networks.TUN_ADDRESS6}'")
        appendLine("socks5:")
        appendLine("  port: $socksPort")
        appendLine("  address: ${Networks.LOOPBACK_TEXT}")
        // UDP travels inside the SOCKS5 TCP connection (hev's UDP-in-TCP), one connection per flow.
        appendLine("  udp: 'tcp'")
        appendLine("  username: '$username'")
        appendLine("  password: '$password'")
        appendLine("misc:")
        appendLine("  tcp-read-write-timeout: 300000")
        appendLine("  udp-read-write-timeout: 30000")
        appendLine("  log-file: '${logFile.path}'")
        appendLine("  log-level: warn")
    }

    /** False when it was already running or couldn't start; [fd] stays owned by the caller. */
    fun start(configFile: File, fd: Int): Boolean = TProxyService.TProxyStartService(configFile.path, fd)

    /** Blocks until the tunnel thread has exited; does nothing when it isn't running. */
    fun stop() {
        TProxyService.TProxyStopService()
    }
}
