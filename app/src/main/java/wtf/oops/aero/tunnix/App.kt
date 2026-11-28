package wtf.oops.aero.tunnix

import android.app.Application
import android.content.Context
import okhttp3.OkHttpClient
import wtf.oops.aero.tunnix.data.AppSettings
import wtf.oops.aero.tunnix.data.CredentialStore
import wtf.oops.aero.tunnix.device.Device
import wtf.oops.aero.tunnix.tunnel.Notifications
import java.util.concurrent.TimeUnit

class App : Application() {
    lateinit var settings: AppSettings
        private set
    lateinit var credentials: CredentialStore
        private set

    /** For Google's APIs and Cloud Shell. The app is never routed through its own VPN. */
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        credentials = CredentialStore(this)
        Notifications.createChannel(this)
        EventLog.info("app", "Tunnix ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA}) on ${Device.describe()}")
    }
}

val Context.app: App get() = applicationContext as App
