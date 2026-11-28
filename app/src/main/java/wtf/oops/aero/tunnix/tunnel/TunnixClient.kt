package wtf.oops.aero.tunnix.tunnel

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import wtf.oops.aero.tunnix.core.Redact
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The tunnix client process: a SOCKS5 + HTTP proxy on a loopback port that carries connections
 * to the tunnix server in Cloud Shell. It runs the real tunnix binary the APK ships as
 * libtunnix.so, with a config file it re-reads every few seconds.
 */
class TunnixClient(context: Context, private val onLine: (String) -> Unit) {
    private val binary = File(context.applicationInfo.nativeLibraryDir, "libtunnix.so")
    private val dir = File(context.noBackupFilesDir, "tunnix")
    private val config = File(dir, "config.toml")

    @Volatile
    private var process: Process? = null

    /** The loopback port tunnix listens on; 0 before the first start. */
    @Volatile
    var port: Int = 0
        private set

    val isAlive: Boolean get() = process?.isAlive == true

    /** Replaces the config. A running client picks up a new cookie or password by itself. */
    fun writeConfig(text: String) {
        dir.mkdirs()
        val partial = File(dir, "config.toml.tmp")
        partial.writeText(text)
        // The config holds the password and cookie: only this app may read it.
        partial.setReadable(false, false)
        partial.setReadable(true, true)
        if (!partial.renameTo(config)) throw IOException("could not save the tunnix config")
    }

    /** Starts tunnix with the config already written for [port]. */
    fun start(port: Int) {
        if (!binary.canExecute()) {
            throw TunnelException(Problem.INTERNAL, "This build has no tunnix binary at ${binary.path}")
        }
        val builder = ProcessBuilder(binary.path, "client", "-f", config.path)
            .directory(dir)
            .redirectErrorStream(true)
        builder.environment().apply {
            put("HOME", dir.path)
            keys.filter { it.lowercase().endsWith("_proxy") }.forEach { remove(it) }
        }
        val started = builder.start()
        process = started
        this.port = port
        thread(name = "tunnix-output", isDaemon = true) {
            try {
                started.inputStream.bufferedReader().forEachLine { onLine(Redact.logLine(it)) }
            } catch (e: IOException) {
                // The process is gone.
            }
        }
    }

    /** Waits until tunnix accepts connections; false when it died or took too long. */
    suspend fun awaitListening(timeoutMillis: Long = 15_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (!isAlive) return false
            val accepting = withContext(Dispatchers.IO) {
                try {
                    Socket().use { it.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 500) }
                    true
                } catch (e: IOException) {
                    false
                }
            }
            if (accepting) return true
            delay(200)
        }
        return false
    }

    /** Suspends until the process exits and returns its exit code. */
    suspend fun awaitExit(): Int {
        val running = process ?: return -1
        return runInterruptible(Dispatchers.IO) { running.waitFor() }
    }

    fun stop() {
        val running = process ?: return
        process = null
        running.destroy()
        try {
            if (!running.waitFor(2, TimeUnit.SECONDS)) running.destroyForcibly()
        } catch (e: InterruptedException) {
            running.destroyForcibly()
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        /** A loopback port nothing listens on right now. */
        fun freePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        fun portFree(port: Int): Boolean = try {
            ServerSocket(port, 1, InetAddress.getLoopbackAddress()).use { true }
        } catch (e: IOException) {
            false
        }
    }
}
