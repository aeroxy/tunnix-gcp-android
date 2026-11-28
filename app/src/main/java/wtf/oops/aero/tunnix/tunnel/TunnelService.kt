package wtf.oops.aero.tunnix.tunnel

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import wtf.oops.aero.tunnix.BuildConfig
import wtf.oops.aero.tunnix.EventLog
import wtf.oops.aero.tunnix.MainActivity
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.cloud.AccessTokens
import wtf.oops.aero.tunnix.cloud.CloudShellApi
import wtf.oops.aero.tunnix.cloud.CloudShellSsh
import wtf.oops.aero.tunnix.cloud.GoogleAuth
import wtf.oops.aero.tunnix.core.AppMode
import wtf.oops.aero.tunnix.core.CloudShellCookie
import wtf.oops.aero.tunnix.core.DestinationMode
import wtf.oops.aero.tunnix.core.FakeIpPool
import wtf.oops.aero.tunnix.core.Networks
import wtf.oops.aero.tunnix.core.RemoteSetup
import wtf.oops.aero.tunnix.core.TunnixConfig
import wtf.oops.aero.tunnix.data.Routing
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * The VPN. Connecting follows tunnix-up: sign in with the ADC file, start Cloud Shell, keep the
 * tunnix server there current over SSH, authorize the web host with a fresh cookie, run the tunnix
 * client, and prove traffic flows. Only then does the VPN interface go up, feeding
 * hev-socks5-tunnel, which hands everything to the [Router].
 *
 * Everything that changes the VPN after that (applying new settings, rebuilding the tunnel when
 * tunnix exits, renewing the cookie) runs one step at a time in the session coroutine, so none of
 * it races another or the teardown. Once the VPN is up it stays up until the user disconnects:
 * when the tunnel can't be rebuilt, what was meant for it is cut off rather than sent out directly.
 */
class TunnelService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var session: Job? = null
    private lateinit var client: TunnixClient
    private val fakeIps = FakeIpPool()
    private val directIps = DirectIpCache()

    // hev logs in to the router with these, fresh for each session; any other app on the phone can't.
    private var routerUser = ""
    private var routerPassword = ""

    // Held by a session from start to the end of its teardown, so the next one can't overlap it.
    private val sessionLock = Mutex()

    // The newest start request Android delivered, for stopping only when no newer one is waiting.
    @Volatile
    private var lastStartId = 0

    @Volatile
    private var policy = Routing().policy()

    // Guarded by `this`: changed when the VPN interface is swapped and when it is torn down.
    private var router: Router? = null
    private var tun: ParcelFileDescriptor? = null
    private var hevRunning = false
    private var closed = false

    private val networkChanges = Channel<Unit>(Channel.CONFLATED)
    private val reloads = Channel<Unit>(Channel.CONFLATED)
    private val retries = Channel<Unit>(Channel.CONFLATED)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    // The connection tunnix currently uses.
    private var cloudShell: CloudShellApi? = null
    private var serverUrl: String? = null
    private var serverPassword: String? = null
    private var cookieExpiry: Long? = null
    private var exitIp = ""
    private var host = ""
    private var connectedSince = 0L

    override fun onCreate() {
        super.onCreate()
        client = TunnixClient(this) { EventLog.info("tunnix", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val current = session
        // A cancelled session may still be tearing down; it no longer counts as running.
        val running = current != null && current.isActive && !current.isCancelled
        when (intent?.action) {
            ACTION_STOP -> {
                if (current?.isActive == true) current.cancel() else stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_RELOAD -> {
                if (running) {
                    reloads.trySend(Unit)
                    return START_STICKY
                }
                if (current?.isActive != true) stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        // ACTION_START, or Android starting an always-on VPN (null intent or SERVICE_INTERFACE).
        goForeground(if (running) describe(TunnelStatus.state.value) else getString(R.string.status_connecting))
        if (running) {
            // Connect pressed again while the tunnel is down behind the VPN: try now.
            retries.trySend(Unit)
        } else {
            // Connecting right after disconnecting: the lock waits out the old session's teardown,
            // and cancelling this one while it waits leaves that teardown alone.
            session = scope.launch { sessionLock.withLock { runSession() } }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        // Another VPN took over, or the user turned this one off in Android's settings.
        session?.cancel()
    }

    override fun onDestroy() {
        scope.cancel()
        teardown()
        super.onDestroy()
    }

    private suspend fun runSession() {
        val failure = try {
            synchronized(this) { closed = false }
            routerUser = randomHex(16)
            routerPassword = randomHex(32)
            watchNetwork()
            validate(app.settings.routing.value)
            connect { report(TunnelState.Connecting(it)) }
            report(TunnelState.Connecting(Step.VPN))
            establish()
            connectedSince = System.currentTimeMillis()
            report(connectedState())
            supervise()
            null
        } catch (e: TunnelException) {
            e
        } catch (e: CancellationException) {
            null
        } catch (e: Exception) {
            TunnelException(Problem.INTERNAL, e.message ?: e.javaClass.simpleName, cause = e)
        }
        // Stopping closes sockets under running work, which can surface as an I/O error: not a failure.
        val failed = failure?.takeIf { currentCoroutineContext().isActive }
        val me = currentCoroutineContext()[Job]
        withContext(NonCancellable) {
            teardown()
            // On the main thread, like onStartCommand, so a start request can't slip in between the
            // check and the stop. A newer session that is still live (connect right after disconnect)
            // owns the service; one cancelled while it waited for this teardown doesn't.
            withContext(Dispatchers.Main) {
                val successor = session
                if (successor !== me && successor?.isActive == true) return@withContext
                if (failed != null) {
                    EventLog.error(TAG, failed.message.orEmpty(), failed.cause)
                    TunnelStatus.set(TunnelState.Failed(failed.problem, failed.message.orEmpty(), failed.link))
                } else {
                    TunnelStatus.set(TunnelState.Off)
                }
                ServiceCompat.stopForeground(this@TunnelService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                // Stops only if no newer start request is still on its way in.
                stopSelf(lastStartId)
            }
        }
    }

    private fun validate(routing: Routing) {
        if (routing.appMode == AppMode.ONLY && routing.apps.isEmpty()) {
            throw TunnelException(Problem.SETTINGS, getString(R.string.error_no_apps))
        }
        if (routing.destinationMode == DestinationMode.ONLY && routing.hosts.isEmpty() && routing.networks.isEmpty()) {
            throw TunnelException(Problem.SETTINGS, getString(R.string.error_no_destinations))
        }
    }

    /** Everything up to a working tunnix client; also how the tunnel is rebuilt after a failure. */
    private suspend fun connect(onStep: (Step) -> Unit) {
        onStep(Step.SIGN_IN)
        val user = app.credentials.user() ?: throw TunnelException(Problem.NO_CREDENTIALS, getString(R.string.error_no_credentials))
        val tokens = AccessTokens(GoogleAuth(app.http), user)
        tokens.get()
        val api = CloudShellApi(app.http, { tokens.get() }, app.settings.quotaProject.value ?: user.quotaProjectId)

        onStep(Step.CLOUD_SHELL)
        val environment = api.ensureRunning { EventLog.info(TAG, "Starting Cloud Shell, which takes about half a minute") }
        EventLog.info(TAG, "Cloud Shell is running at ${environment.webHost}")

        onStep(Step.SERVER)
        val token = api.generateAccessToken()
        val password = setUpServer(environment, token)

        onStep(Step.AUTHORIZE)
        val url = "https://${RemoteSetup.PORT}-${environment.webHost}/"
        val cookie = CloudShellCookie.header(token)
        if (!webHostAccepts(url, cookie)) throw TunnelException(Problem.TUNNEL, getString(R.string.error_web_host))

        onStep(Step.CLIENT)
        startClient(url, password, cookie)
        exitIp = probe() ?: throw TunnelException(Problem.TUNNEL, getString(R.string.error_no_traffic))
        EventLog.info(TAG, "The tunnel works: traffic leaves Cloud Shell from $exitIp")
        cloudShell = api
        host = environment.webHost
        cookieExpiry = CloudShellCookie.expiry(token)
    }

    /** Runs assets/cloudshell-setup.sh in Cloud Shell and returns the server password it reports. */
    private suspend fun setUpServer(environment: CloudShellApi.Environment, token: String): String {
        val template = try {
            assets.open("cloudshell-setup.sh").use { it.readBytes().decodeToString() }
        } catch (e: IOException) {
            throw TunnelException(Problem.INTERNAL, "The setup script is missing from the app", cause = e)
        }
        val script = RemoteSetup.render(
            template,
            BuildConfig.TUNNIX_VERSION,
            BuildConfig.TUNNIX_LINUX_SHA256,
            app.credentials.customPassword(),
        )
        var reported: String? = null
        val status = withTimeoutOrNull(SETUP_TIMEOUT_MS) {
            CloudShellSsh(app.http).run(environment, token, script) { line ->
                if (RemoteSetup.isReport(line)) reported = RemoteSetup.passwordFrom(line) else EventLog.info("cloudshell", line)
            }
        } ?: throw TunnelException(Problem.SERVER_SETUP, getString(R.string.error_setup_timeout))
        if (status != 0) throw TunnelException(Problem.SERVER_SETUP, getString(R.string.error_setup_failed, status))
        return reported ?: throw TunnelException(Problem.SERVER_SETUP, getString(R.string.error_setup_no_password))
    }

    /** Whether Cloud Shell's web host lets the cookie through to the server's health check. */
    private suspend fun webHostAccepts(url: String, cookie: String): Boolean = withContext(Dispatchers.IO) {
        val http = app.http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val request = Request.Builder()
            .url(url + "health")
            .header("Cookie", cookie)
            .header("User-Agent", TunnixConfig.USER_AGENT)
            .build()
        repeat(3) { attempt ->
            try {
                val ok = http.newCall(request).execute().use { it.code == 200 && it.peekBody(64).string().trim() == "ok" }
                if (ok) return@withContext true
            } catch (e: IOException) {
                EventLog.warn(TAG, "Checking the web host failed (attempt ${attempt + 1})", e)
            }
            delay(2_000)
        }
        false
    }

    private suspend fun startClient(url: String, password: String, cookie: String) {
        try {
            if (client.isAlive && url == serverUrl) {
                // tunnix re-reads its config, so a new cookie or password applies without a restart.
                client.writeConfig(TunnixConfig.render(url, password, client.port, cookie))
            } else {
                client.stop()
                val port = client.port.takeIf { it != 0 && TunnixClient.portFree(it) } ?: TunnixClient.freePort()
                client.writeConfig(TunnixConfig.render(url, password, port, cookie))
                client.start(port)
                if (!client.awaitListening()) throw TunnelException(Problem.TUNNEL, getString(R.string.error_client_start))
            }
        } catch (e: IOException) {
            // Writing the config or starting the process: worth retrying, like any tunnel failure.
            throw TunnelException(Problem.TUNNEL, getString(R.string.error_client_start), cause = e)
        }
        serverUrl = url
        serverPassword = password
    }

    /** The address traffic leaves Cloud Shell from, fetched through tunnix; null when nothing comes back. */
    private suspend fun probe(): String? = withContext(Dispatchers.IO) {
        val http = app.http.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(Networks.LOOPBACK, client.port)))
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        // HTTPS: the app targets Android 9+, where cleartext requests are refused before they're sent.
        val request = Request.Builder().url("https://ifconfig.me/ip").header("User-Agent", "curl/8.7.1").build()
        repeat(8) { attempt ->
            try {
                http.newCall(request).execute().use { response ->
                    val ip = response.peekBody(256).string().trim()
                    if (response.isSuccessful && IP.matches(ip)) return@withContext ip
                }
            } catch (e: IOException) {
                EventLog.info(TAG, "Probe ${attempt + 1} through the tunnel failed: ${e.message}")
            }
            if (!client.isAlive) return@withContext null
            delay(2_000)
        }
        null
    }

    /**
     * Builds the VPN interface from the settings as they are now and moves hev onto it. The new
     * rules take effect with the new interface; a failure before the swap leaves the old one working.
     */
    private fun establish() {
        val routing = app.settings.routing.value
        validate(routing)
        val next = routing.policy()
        val routes = next.routes()
        val ipv6 = routes.any { it.isIpv6 }
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(MTU)
            .addAddress(Networks.TUN_ADDRESS, 30)
            .addDnsServer(Networks.DNS_ADDRESS)
            // Inherits the network underneath: metered only when that is.
            .setMetered(false)
            .setConfigureIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
        if (ipv6) {
            builder.addAddress(Networks.TUN_ADDRESS6, 126)
        } else {
            // Without this Android blocks IPv6 for the apps in the VPN instead of letting it go direct.
            builder.allowFamily(OsConstants.AF_INET6)
        }
        routes.forEach { builder.addRoute(it.addressText, it.prefix) }
        applyApps(builder, routing)
        synchronized(this) {
            if (closed) throw CancellationException("disconnecting")
            // Everything that can fail on its own happens before the swap, while the old interface
            // still works: the router and hev's config.
            val active = router ?: try {
                Router(
                    tunnixPort = { client.port },
                    policy = { policy },
                    fakeIps = fakeIps,
                    directIps = directIps,
                    dns = DnsHandler({ policy }, fakeIps, directIps, SystemDns(), TunnelDns { client.port }),
                    username = routerUser,
                    password = routerPassword,
                ).also {
                    it.start()
                    router = it
                }
            } catch (e: IOException) {
                throw TunnelException(Problem.VPN, getString(R.string.error_hev), cause = e)
            }
            val config = File(cacheDir, "hev.yaml")
            try {
                val log = File(cacheDir, "hev.log").apply { delete() }
                config.writeText(Hev.config(active.port, routerUser, routerPassword, ipv6, MTU, log))
            } catch (e: IOException) {
                throw TunnelException(Problem.VPN, getString(R.string.error_hev), cause = e)
            }
            val fd = builder.establish() ?: throw TunnelException(Problem.VPN, getString(R.string.error_vpn_refused))
            // The new interface is live: it owns the session's teardown from here, its rules apply,
            // and addresses remembered as direct under the old ones no longer count.
            stopHev()
            closeTun()
            tun = fd
            policy = next
            directIps.clear()
            if (!Hev.start(config, fd.fd)) throw TunnelException(Problem.VPN, getString(R.string.error_hev))
            hevRunning = true
            TunnelStatus.setApplied(routing)
        }
        EventLog.info(TAG, "VPN up: ${routes.size} routes, apps ${routing.appMode.name.lowercase()}, destinations ${routing.destinationMode.name.lowercase()}")
    }

    /** The app itself always stays outside the VPN: tunnix and the router's direct sockets must not loop. */
    private fun applyApps(builder: Builder, routing: Routing) {
        val others = routing.apps - packageName
        when (routing.appMode) {
            AppMode.ALL -> builder.addDisallowedApplication(packageName)
            AppMode.ONLY -> {
                val added = others.count { app ->
                    try {
                        builder.addAllowedApplication(app)
                        true
                    } catch (e: PackageManager.NameNotFoundException) {
                        EventLog.warn(TAG, "$app is no longer installed")
                        false
                    }
                }
                // Allowing none would put every app in the VPN; refuse instead.
                if (added == 0) throw TunnelException(Problem.SETTINGS, getString(R.string.error_no_apps))
            }
            AppMode.EXCEPT -> {
                builder.addDisallowedApplication(packageName)
                others.forEach { app ->
                    try {
                        builder.addDisallowedApplication(app)
                    } catch (e: PackageManager.NameNotFoundException) {
                        EventLog.warn(TAG, "$app is no longer installed")
                    }
                }
            }
        }
    }

    /** Keeps the tunnel alive until stopped: each event is handled to completion before the next. */
    private suspend fun supervise() = coroutineScope {
        while (true) {
            val exited = async { client.awaitExit() }
            val event = withTimeoutOrNull(COOKIE_CHECK_MS) {
                select<Event> {
                    exited.onAwait { Event.Exited(it) }
                    reloads.onReceive { Event.Reload }
                }
            } ?: Event.CookieCheck
            if (event !is Event.Exited) exited.cancel()
            when (event) {
                is Event.Exited -> rebuild(getString(R.string.reason_tunnix_exited, event.code))
                Event.Reload -> applyRouting()
                Event.CookieCheck -> renewCookie()
            }
        }
    }

    private sealed interface Event {
        data class Exited(val code: Int) : Event

        data object Reload : Event

        data object CookieCheck : Event
    }

    /** Rebuilds the tunnel behind the VPN, retrying until it works or the user disconnects. */
    private suspend fun rebuild(reason: String) {
        EventLog.warn(TAG, reason)
        var attempt = 0
        while (true) {
            attempt++
            report(TunnelState.Reconnecting(reason, attempt))
            try {
                connect {}
                report(connectedState())
                return
            } catch (e: TunnelException) {
                if (!e.problem.retryable) {
                    blockUntilRetry(e)
                    attempt = 0
                    continue
                }
                EventLog.warn(TAG, "Reconnecting failed (attempt $attempt): ${e.message}")
                // Wait, but try again at once when the phone changes networks or the user asks.
                withTimeoutOrNull(retryDelay(attempt)) {
                    select<Unit> {
                        networkChanges.onReceive {}
                        retries.onReceive {}
                    }
                }
            }
        }
    }

    /** Applies changed app or site settings to the running VPN without rebuilding the tunnel. */
    private suspend fun applyRouting() {
        while (true) {
            try {
                establish()
                // Also clears a "tunnel down" left by an earlier attempt that broke forwarding.
                report(connectedState())
                return
            } catch (e: TunnelException) {
                if (hevRunning) {
                    // It failed before the swap: the VPN still runs on the previous settings.
                    EventLog.warn(TAG, "Couldn't apply the new settings: ${e.message}")
                    return
                }
                blockUntilRetry(e)
            }
        }
    }

    /**
     * Keeps the VPN up, so what was meant for the tunnel is cut off rather than sent out directly,
     * until the user asks to try again; disconnecting cancels this.
     */
    private suspend fun blockUntilRetry(e: TunnelException) {
        EventLog.error(TAG, e.message.orEmpty(), e.cause)
        retries.tryReceive() // A request from before this failure isn't an answer to it.
        report(TunnelState.Failed(e.problem, e.message.orEmpty(), e.link, blocking = true))
        retries.receive()
    }

    private suspend fun renewCookie() {
        val expiry = cookieExpiry ?: return
        if (expiry - System.currentTimeMillis() / 1000 > COOKIE_MIN_LIFE_S) return
        val api = cloudShell ?: return
        val url = serverUrl ?: return
        val password = serverPassword ?: return
        try {
            val token = api.generateAccessToken()
            client.writeConfig(TunnixConfig.render(url, password, client.port, CloudShellCookie.header(token)))
            cookieExpiry = CloudShellCookie.expiry(token)
            EventLog.info(TAG, "Renewed the Cloud Shell cookie")
        } catch (e: TunnelException) {
            EventLog.warn(TAG, "Couldn't renew the Cloud Shell cookie: ${e.message}")
        } catch (e: IOException) {
            EventLog.warn(TAG, "Couldn't save the renewed cookie", e)
        }
    }

    private fun watchNetwork() {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networkChanges.trySend(Unit)
            }
        }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(callback)
        networkCallback = callback
    }

    private fun teardown() {
        synchronized(this) {
            closed = true
            stopHev()
            closeTun()
            router?.close()
            router = null
        }
        networkCallback?.let { callback ->
            runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback) }
        }
        networkCallback = null
        client.stop()
        TunnelStatus.setApplied(null)
        cloudShell = null
        serverUrl = null
        serverPassword = null
        cookieExpiry = null
    }

    private fun stopHev() {
        if (hevRunning) Hev.stop()
        hevRunning = false
    }

    private fun closeTun() {
        tun?.let { runCatching { it.close() } }
        tun = null
    }

    private fun connectedState() = TunnelState.Connected(connectedSince, exitIp, host)

    private fun report(state: TunnelState) {
        TunnelStatus.set(state)
        Notifications.update(this, describe(state))
    }

    private fun describe(state: TunnelState): String = when (state) {
        is TunnelState.Connecting -> getString(stepLabel(state.step))
        is TunnelState.Connected -> getString(R.string.status_connected_via, state.exitIp)
        is TunnelState.Reconnecting -> getString(R.string.status_reconnecting)
        is TunnelState.Failed -> getString(if (state.blocking) R.string.status_blocked_notification else R.string.status_failed)
        TunnelState.Off -> getString(R.string.status_connecting)
    }

    private fun goForeground(text: String) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, Notifications.ID, Notifications.build(this, text), type)
    }

    private fun retryDelay(attempt: Int): Long = (5_000L shl (attempt - 1).coerceAtMost(5)).coerceAtMost(120_000L)

    companion object {
        const val ACTION_START = "wtf.oops.aero.tunnix.action.START"
        const val ACTION_STOP = "wtf.oops.aero.tunnix.action.STOP"
        const val ACTION_RELOAD = "wtf.oops.aero.tunnix.action.RELOAD"
        const val MTU = 1500
        private const val TAG = "tunnel"
        private const val SETUP_TIMEOUT_MS = 10 * 60_000L
        private const val COOKIE_CHECK_MS = 10 * 60_000L

        /** Renew the cookie once it has less than this left; a new one lasts 24 hours. */
        private const val COOKIE_MIN_LIFE_S = 3_600L
        private val IP = Regex("[0-9a-fA-F:.]+")

        fun intent(context: Context, action: String): Intent = Intent(context, TunnelService::class.java).setAction(action)

        private fun randomHex(bytes: Int): String =
            ByteArray(bytes).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
