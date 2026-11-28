package wtf.oops.aero.tunnix.tunnel

import wtf.oops.aero.tunnix.EventLog
import wtf.oops.aero.tunnix.core.FakeIpPool
import wtf.oops.aero.tunnix.core.Networks
import wtf.oops.aero.tunnix.core.Route
import wtf.oops.aero.tunnix.core.RoutePolicy
import wtf.oops.aero.tunnix.core.Socks5
import wtf.oops.aero.tunnix.core.Target
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The SOCKS5 server hev-socks5-tunnel hands the VPN's traffic to. For each connection (and each
 * UDP datagram) it decides with the [policy] whether it goes through tunnix, to Cloud Shell, or
 * straight out on the phone's own network. The app is excluded from its own VPN, so its direct
 * sockets never loop back into it.
 *
 * tunnix only carries TCP. UDP bound for the tunnel is dropped, which makes apps fall back to TCP
 * where they can (QUIC to HTTPS, for example); DNS is answered by [dns] before that rule applies.
 *
 * Any app on the phone can reach a loopback port, so the router only serves clients that log in
 * with [username] and [password]: a fresh pair per VPN, known only to hev.
 */
class Router(
    private val tunnixPort: () -> Int,
    private val policy: () -> RoutePolicy,
    private val fakeIps: FakeIpPool,
    private val directIps: DirectIpCache,
    private val dns: DnsHandler,
    private val username: String,
    private val password: String,
) : Closeable {
    private val server = ServerSocket(0, 128, Networks.LOOPBACK)
    private val threads: ExecutorService = Executors.newCachedThreadPool(SmallThreads())
    private val open: MutableSet<Closeable> = ConcurrentHashMap.newKeySet()
    private val droppedUdpLogged = ConcurrentHashMap<String, Long>()
    private val dnsAddress = InetAddress.getByAddress(Networks.DNS.addressBytes())

    @Volatile
    private var closed = false

    val port: Int = server.localPort

    fun start() {
        threads.execute {
            while (!closed) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    if (!closed) EventLog.warn(TAG, "Stopped accepting connections", e)
                    return@execute
                }
                // Registered before anything else, so close() reaches it; one that raced close() goes now.
                open += socket
                if (closed) {
                    open -= socket
                    quietly(socket)
                    return@execute
                }
                try {
                    threads.execute { serve(socket) }
                } catch (e: RejectedExecutionException) {
                    open -= socket
                    quietly(socket)
                    return@execute
                }
            }
        }
    }

    override fun close() {
        closed = true
        quietly(server)
        open.forEach(::quietly)
        threads.shutdownNow()
    }

    private fun serve(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            // A client that stalls mid-handshake must not hold a thread forever.
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = socket.getOutputStream()
            if (!logIn(input, output)) return
            if (input.readUnsignedByte() != Socks5.VERSION) return
            val command = input.readUnsignedByte()
            input.readUnsignedByte() // Reserved.
            val target = Socks5.readTarget(input, input.readUnsignedByte())
            // Connections and UDP flows may sit idle for long; hev closes them when they time out.
            socket.soTimeout = 0
            when (command) {
                Socks5.CMD_CONNECT -> connect(socket, input, output, target)
                Socks5.CMD_UDP_IN_TCP -> relayUdp(input, output)
                else -> output.write(Socks5.reply(Socks5.REP_COMMAND_NOT_SUPPORTED))
            }
        } catch (e: IOException) {
            // The app or hev closed the connection; nothing to report.
        } catch (e: Exception) {
            // Anything else would end the app from a pool thread; one connection fails instead.
            EventLog.warn(TAG, "A connection failed", e)
        } finally {
            open -= socket
            quietly(socket)
        }
    }

    /** SOCKS5 method negotiation, requiring RFC 1929 username/password; false when refused. */
    private fun logIn(input: DataInputStream, output: OutputStream): Boolean {
        if (input.readUnsignedByte() != Socks5.VERSION) return false
        val methods = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
        if (Socks5.METHOD_PASSWORD.toByte() !in methods) {
            output.write(byteArrayOf(Socks5.VERSION.toByte(), Socks5.METHOD_NONE_ACCEPTABLE.toByte()))
            return false
        }
        output.write(byteArrayOf(Socks5.VERSION.toByte(), Socks5.METHOD_PASSWORD.toByte()))
        if (input.readUnsignedByte() != 1) return false
        val user = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
        val pass = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
        val accepted = MessageDigest.isEqual(user, username.toByteArray()) && MessageDigest.isEqual(pass, password.toByteArray())
        output.write(byteArrayOf(1, if (accepted) 0 else 1))
        return accepted
    }

    // ---- TCP ----

    private fun connect(client: Socket, clientIn: InputStream, clientOut: OutputStream, requested: Target) {
        if (requested is Target.Ip && requested.address.address in Networks.TUN) {
            // DNS over TCP, which resolvers fall back to for answers too big for UDP.
            if (requested.address == dnsAddress && requested.port == 53) {
                clientOut.write(Socks5.reply(Socks5.REP_SUCCEEDED))
                return serveDnsOverTcp(DataInputStream(clientIn), clientOut)
            }
            // Nothing else listens on the VPN's own addresses. Refusing at once matters for Android's
            // Private DNS probe (port 853 on the DNS address), which otherwise waits out a timeout
            // before falling back to plain DNS.
            return clientOut.write(Socks5.reply(Socks5.REP_CONNECTION_REFUSED))
        }
        // A fake address from before the app restarted maps to no name; the app will look it up again.
        val target = resolve(requested) ?: return clientOut.write(Socks5.reply(Socks5.REP_HOST_UNREACHABLE))
        val upstream = when (route(target)) {
            Route.TUNNEL -> openTunnel(target, clientOut)
            Route.DIRECT -> openDirect(target, clientOut)
        } ?: return
        val (socket, upstreamIn) = upstream
        open += socket
        try {
            val upload = threads.submit(Runnable { pump(clientIn, socket) })
            pump(upstreamIn, client)
            upload.get()
        } catch (e: Exception) {
            // Either side failed; closing both below ends the other direction too.
        } finally {
            open -= socket
            quietly(socket)
        }
    }

    /** Each query is a 2-byte length and the message, both ways (RFC 1035 4.2.2). */
    private fun serveDnsOverTcp(input: DataInputStream, output: OutputStream) {
        while (true) {
            val length = try {
                input.readUnsignedShort()
            } catch (e: EOFException) {
                return
            }
            val query = ByteArray(length).also { input.readFully(it) }
            val answer = CompletableFuture<ByteArray>()
            dns.handle(query) { answer.complete(it) }
            val response = try {
                answer.get(DNS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                return
            }
            output.write(byteArrayOf((response.size shr 8).toByte(), response.size.toByte()) + response)
            output.flush()
        }
    }

    /** Through tunnix: a SOCKS5 CONNECT to its local port, with the name when there is one. */
    private fun openTunnel(target: Target, clientOut: OutputStream): Pair<Socket, InputStream>? {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(Networks.LOOPBACK, tunnixPort()), 5_000)
            socket.tcpNoDelay = true
            // tunnix replies once Cloud Shell reached the target, so allow for that, but not forever.
            socket.soTimeout = TUNNEL_CONNECT_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val reply = Socks5.connect(input, socket.getOutputStream(), target)
            clientOut.write(Socks5.reply(reply))
            if (reply != Socks5.REP_SUCCEEDED) {
                quietly(socket)
                return null
            }
            socket.soTimeout = 0
            // Read through the buffered stream: it may already hold the first bytes from the far end.
            return socket to input
        } catch (e: IOException) {
            quietly(socket)
            replyQuietly(clientOut, Socks5.REP_GENERAL_FAILURE)
            return null
        }
    }

    private fun openDirect(target: Target, clientOut: OutputStream): Pair<Socket, InputStream>? {
        val socket = Socket()
        return try {
            socket.connect(InetSocketAddress(addressOf(target), target.port), 10_000)
            socket.tcpNoDelay = true
            clientOut.write(Socks5.reply(Socks5.REP_SUCCEEDED))
            socket to socket.getInputStream()
        } catch (e: IOException) {
            quietly(socket)
            val code = when (e) {
                is UnknownHostException, is SocketTimeoutException -> Socks5.REP_HOST_UNREACHABLE
                is ConnectException -> Socks5.REP_CONNECTION_REFUSED
                else -> Socks5.REP_GENERAL_FAILURE
            }
            replyQuietly(clientOut, code)
            null
        }
    }

    /** Copies until [from] ends, then passes the half-close on; on an error, closes [to] outright. */
    private fun pump(from: InputStream, to: Socket) {
        val buffer = ByteArray(16 * 1024)
        try {
            val out = to.getOutputStream()
            while (true) {
                val count = from.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
            }
            to.shutdownOutput()
        } catch (e: IOException) {
            quietly(to)
        }
    }

    // ---- UDP ----

    private fun relayUdp(input: DataInputStream, output: OutputStream) {
        output.write(Socks5.reply(Socks5.REP_SUCCEEDED))
        UdpSession(output).use { session ->
            while (true) {
                val datagram = Socks5.readDatagram(input) ?: break
                val target = datagram.target
                if (target is Target.Ip && target.port == 53 && target.address == dnsAddress) {
                    dns.handle(datagram.data) { answer -> session.reply(target, answer, answer.size) }
                    continue
                }
                if (target is Target.Ip && target.address.address in Networks.TUN) continue
                val resolved = resolve(target) ?: continue
                when (route(resolved)) {
                    Route.TUNNEL -> logDroppedUdp(resolved)
                    Route.DIRECT -> session.send(resolved, target, datagram.data)
                }
            }
        }
    }

    /** One UDP flow from hev; direct datagrams go out through a socket of its own. */
    private inner class UdpSession(private val toHev: OutputStream) : Closeable {
        @Volatile
        private var socket: DatagramSocket? = null

        // What the app sent to (maybe a fake address) for each real peer, to answer as that.
        private val seenAs = ConcurrentHashMap<InetSocketAddress, Target>()

        fun send(target: Target, asSeen: Target, data: ByteArray) {
            try {
                val peer = InetSocketAddress(addressOf(target), target.port)
                seenAs[peer] = asSeen
                val direct = socket ?: DatagramSocket().also {
                    socket = it
                    threads.execute { receive(it) }
                }
                direct.send(DatagramPacket(data, data.size, peer))
            } catch (e: Exception) {
                // A datagram that can't be sent (or a router closing meanwhile) is simply lost, as UDP allows.
            }
        }

        @Synchronized
        fun reply(from: Target, data: ByteArray, length: Int) {
            try {
                toHev.write(Socks5.encodeDatagram(from, data, length))
                toHev.flush()
            } catch (e: IOException) {
                // hev closed the flow.
            }
        }

        private fun receive(direct: DatagramSocket) {
            val buffer = ByteArray(65_535)
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                while (true) {
                    packet.length = buffer.size
                    direct.receive(packet)
                    val peer = InetSocketAddress(packet.address, packet.port)
                    reply(seenAs[peer] ?: Target.Ip(packet.address, packet.port), buffer, packet.length)
                }
            } catch (e: Exception) {
                // Closed with the session (or broken); either way this flow is over.
            }
        }

        override fun close() {
            socket?.close()
        }
    }

    // ---- Shared ----

    /** Turns a fake address back into the name it stands for; null for one no longer known. */
    private fun resolve(target: Target): Target? {
        if (target !is Target.Ip) return target
        val raw = target.address.address
        if (raw !in fakeIps) return target
        return fakeIps.nameFor(raw)?.let { Target.Host(it, target.port) }
    }

    private fun route(target: Target): Route = when (target) {
        is Target.Host -> policy().routeName(target.name)
        is Target.Ip -> if (target.address.address in directIps) Route.DIRECT else policy().routeAddress(target.address.address)
    }

    private fun addressOf(target: Target): InetAddress = when (target) {
        is Target.Ip -> target.address
        is Target.Host -> InetAddress.getByName(target.name)
    }

    /** Once a minute per destination; the map only keeps the destinations of the last minute. */
    private fun logDroppedUdp(target: Target) {
        val key = (target as? Target.Host)?.name ?: (target as Target.Ip).address.hostAddress.orEmpty()
        val now = System.currentTimeMillis()
        val last = droppedUdpLogged[key]
        if (last != null && now - last < 60_000) return
        droppedUdpLogged[key] = now
        if (droppedUdpLogged.size > 256) droppedUdpLogged.entries.removeIf { now - it.value >= 60_000 }
        EventLog.info(TAG, "UDP to $key can't go through the tunnel (it carries TCP only); dropped")
    }

    private fun replyQuietly(out: OutputStream, code: Int) {
        try {
            out.write(Socks5.reply(code))
        } catch (e: IOException) {
            // The app already gave up.
        }
    }

    private fun quietly(closeable: Closeable) {
        try {
            closeable.close()
        } catch (e: IOException) {
            // Already closed.
        }
    }

    /** Daemon threads with small stacks: there are two per open connection. */
    private class SmallThreads : java.util.concurrent.ThreadFactory {
        private val count = AtomicInteger()

        override fun newThread(task: Runnable): Thread =
            Thread(null, task, "router-${count.incrementAndGet()}", 256 * 1024L).apply { isDaemon = true }
    }

    private companion object {
        const val TAG = "router"
        const val HANDSHAKE_TIMEOUT_MS = 10_000
        const val TUNNEL_CONNECT_TIMEOUT_MS = 30_000
        const val DNS_TIMEOUT_MS = 10_000L
    }
}
