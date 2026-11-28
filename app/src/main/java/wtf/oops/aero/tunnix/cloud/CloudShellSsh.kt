package wtf.oops.aero.tunnix.cloud

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Logger
import com.jcraft.jsch.Proxy
import com.jcraft.jsch.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import wtf.oops.aero.tunnix.EventLog
import wtf.oops.aero.tunnix.tunnel.Problem
import wtf.oops.aero.tunnix.tunnel.TunnelException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Runs a script in Cloud Shell over SSH, the way gcs does it: SSH travels over Cloud Shell's
 * WebSocket tunnel (`wss://<webHost>/_cloudshell/tcp/2222`), and port 2222 lets a tunnelled session
 * in with SSH's "none" authentication, so no key is involved. Android has no ssh binary, so JSch
 * speaks SSH here, over a [Proxy] backed by the WebSocket.
 */
class CloudShellSsh(http: OkHttpClient) {
    // The tunnel is idle while the script runs; a read timeout would cut it.
    private val ws = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    /** Runs [script] with bash; [onLine] gets each line of its output. Returns the exit status. */
    suspend fun run(environment: CloudShellApi.Environment, tunnelToken: String, script: String, onLine: (String) -> Unit): Int =
        coroutineScope {
            JSch.setLogger(JschLog)
            val session = JSch().getSession(environment.sshUsername, environment.webHost, PORT)
            session.setProxy(WebSocketProxy(ws, "wss://${environment.webHost}/_cloudshell/tcp/$PORT", tunnelToken))
            // Cloud Shell gets a new host key whenever it starts, so there is nothing to pin.
            session.setConfig("StrictHostKeyChecking", "no")
            // "none" is always tried first and is what port 2222 accepts; nothing else is offered.
            session.setConfig("PreferredAuthentications", "publickey")
            // Key exchanges Android's own crypto provides, so the handshake never depends on JSch
            // probing for curve25519 or ML-KEM support that Android may lack.
            session.setConfig("kex", "ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521,diffie-hellman-group14-sha256")
            session.serverAliveInterval = 15_000
            // JSch blocks in reads that only closing the session ends, so cancelling has to close it.
            val closer = launch {
                try {
                    awaitCancellation()
                } finally {
                    session.disconnect()
                }
            }
            try {
                runInterruptible(Dispatchers.IO) {
                    session.connect(CONNECT_TIMEOUT_MS)
                    val channel = session.openChannel("exec") as ChannelExec
                    channel.setCommand("bash -s 2>&1")
                    val stdin = channel.outputStream
                    val stdout = channel.inputStream
                    channel.connect(CONNECT_TIMEOUT_MS)
                    stdin.write(script.toByteArray())
                    stdin.flush()
                    stdin.close() // EOF: bash -s stops reading the script here.
                    stdout.bufferedReader().forEachLine(onLine)
                    // The exit status can arrive just after the output ends.
                    val deadline = System.currentTimeMillis() + 5_000
                    while (!channel.isClosed && System.currentTimeMillis() < deadline) Thread.sleep(50)
                    channel.exitStatus
                }
            } catch (e: JSchException) {
                throw TunnelException(Problem.SERVER_SETUP, "SSH into Cloud Shell failed: ${e.message}", cause = e)
            } catch (e: IOException) {
                throw TunnelException(Problem.NETWORK, "The SSH connection to Cloud Shell broke: ${e.message}", cause = e)
            } finally {
                closer.cancel()
                session.disconnect()
            }
        }

    private companion object {
        const val PORT = 2222
        const val CONNECT_TIMEOUT_MS = 30_000
    }
}

/** JSch's own log, warnings and worse only. */
private object JschLog : Logger {
    override fun isEnabled(level: Int): Boolean = level >= Logger.WARN

    override fun log(level: Int, message: String) {
        EventLog.warn("ssh", message)
    }
}

/** Hands JSch the WebSocket's binary frames as a byte stream, in both directions. */
private class WebSocketProxy(
    private val http: OkHttpClient,
    private val url: String,
    private val token: String,
) : Proxy {
    private val incoming = LinkedBlockingQueue<ByteArray>()
    private val opened = CountDownLatch(1)

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var failure: Throwable? = null

    private val input = object : InputStream() {
        private var chunk = ByteArray(0)
        private var position = 0
        private var ended = false

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (position >= chunk.size) {
                if (ended) return -1
                val next = incoming.take()
                if (next === END) {
                    ended = true
                    return -1
                }
                chunk = next
                position = 0
            }
            val count = minOf(length, chunk.size - position)
            System.arraycopy(chunk, position, buffer, offset, count)
            position += count
            return count
        }
    }

    private val output = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            val ws = socket ?: throw IOException("the Cloud Shell tunnel is closed")
            if (!ws.send(buffer.toByteString(offset, length))) throw IOException("the Cloud Shell tunnel is closed")
        }
    }

    override fun connect(socketFactory: SocketFactory?, host: String?, port: Int, timeout: Int) {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = opened.countDown()

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = incoming.put(bytes.toByteArray())

            override fun onMessage(webSocket: WebSocket, text: String) = incoming.put(text.toByteArray())

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                incoming.put(END)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = incoming.put(END)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failure = response?.let { IOException("HTTP ${it.code}", t) } ?: t
                opened.countDown()
                incoming.put(END)
            }
        })
        val wait = if (timeout > 0) timeout.toLong() else 30_000L
        if (!opened.await(wait, TimeUnit.MILLISECONDS)) {
            socket?.cancel()
            throw IOException("opening the tunnel to Cloud Shell timed out")
        }
        failure?.let { throw IOException("opening the tunnel to Cloud Shell failed: ${it.message}", it) }
    }

    override fun getInputStream(): InputStream = input

    override fun getOutputStream(): OutputStream = output

    override fun getSocket(): Socket? = null

    override fun close() {
        socket?.close(1000, null)
        incoming.put(END)
    }

    private companion object {
        val END = ByteArray(0)
    }
}
