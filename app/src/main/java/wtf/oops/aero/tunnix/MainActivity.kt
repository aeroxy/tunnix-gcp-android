package wtf.oops.aero.tunnix

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import wtf.oops.aero.tunnix.device.Device
import wtf.oops.aero.tunnix.tunnel.TunnelService
import wtf.oops.aero.tunnix.ui.AppActions
import wtf.oops.aero.tunnix.ui.TunnixApp
import wtf.oops.aero.tunnix.ui.TunnixTheme

class MainActivity : ComponentActivity() {

    // Asked before the first connect on Android 13+, so the VPN's status notification can show.
    private val notificationConsent = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        askVpnConsentThenStart()
    }

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            startTunnel()
        } else {
            EventLog.warn(TAG, "The VPN permission was not granted")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val actions = AppActions(
            connect = ::connect,
            disconnect = { startService(TunnelService.intent(this, TunnelService.ACTION_STOP)) },
            applyRouting = { startService(TunnelService.intent(this, TunnelService.ACTION_RELOAD)) },
            open = ::open,
        )
        setContent { TunnixTheme { TunnixApp(actions) } }
    }

    private fun connect() {
        val needsNotifications = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsNotifications) {
            notificationConsent.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            askVpnConsentThenStart()
        }
    }

    /** Android asks once whether the app may run a VPN; after that, prepare() returns null. */
    private fun askVpnConsentThenStart() {
        val consent = VpnService.prepare(this)
        if (consent == null) startTunnel() else vpnConsent.launch(consent)
    }

    private fun startTunnel() {
        ContextCompat.startForegroundService(this, TunnelService.intent(this, TunnelService.ACTION_START))
    }

    /** Opens another app's screen; some ROMs lack a setting's screen, so fall back to the app's info page. */
    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            EventLog.warn(TAG, "No screen for ${intent.action ?: intent.component}", e)
            try {
                startActivity(Device.appDetails(this))
            } catch (again: ActivityNotFoundException) {
                EventLog.warn(TAG, "No app info screen either", again)
            }
        }
    }

    private companion object {
        const val TAG = "app"
    }
}
