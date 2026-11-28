package wtf.oops.aero.tunnix.device

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

/** What the app can find out about the phone, and the HyperOS / MIUI settings it depends on. */
object Device {
    val isXiaomi: Boolean get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /** E.g. `OS4.0.3.0.WOCCNXM` on HyperOS; null on other phones. */
    val hyperOsVersion: String? by lazy { property("ro.mi.os.version.incremental") }

    fun describe(): String = buildString {
        append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
        hyperOsVersion?.let { append(", HyperOS ").append(it) }
        append(", Android ").append(Build.VERSION.RELEASE)
    }

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * HyperOS/MIUI's own autostart switch (app-op 10008), read through a hidden but callable
     * AppOpsManager method the way Telegram does. Null when it can't be read.
     */
    fun autostartAllowed(context: Context): Boolean? = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val check = AppOpsManager::class.java.getMethod(
            "checkOpNoThrow",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
        )
        (check.invoke(ops, MIUI_OP_AUTO_START, Process.myUid(), context.packageName) as Int) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        null
    }

    /** Asks Android to stop optimizing the app's battery use, i.e. to stop killing it in the background. */
    fun batterySettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

    /** HyperOS's autostart list, or the app's info page where that screen doesn't exist. */
    fun autostartSettings(context: Context): Intent {
        val miui = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        return if (miui.resolveActivity(context.packageManager) != null) miui else appDetails(context)
    }

    fun appDetails(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /**
     * True when Private DNS names a provider. Android then sends every app's DNS queries there
     * instead of to the VPN, so sites can't be told apart and only address rules work.
     */
    fun privateDnsHostname(context: Context): Boolean =
        Settings.Global.getString(context.contentResolver, "private_dns_mode") == "hostname"

    /** HyperOS/MIUI (China builds) only list other apps to apps holding this runtime permission. */
    const val GET_INSTALLED_APPS = "com.android.permission.GET_INSTALLED_APPS"

    fun installedAppsPermissionMissing(context: Context): Boolean {
        val defined = try {
            context.packageManager.getPermissionInfo(GET_INSTALLED_APPS, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
        return defined && context.checkSelfPermission(GET_INSTALLED_APPS) != PackageManager.PERMISSION_GRANTED
    }

    private const val MIUI_OP_AUTO_START = 10008

    private fun property(name: String): String? = try {
        ProcessBuilder("getprop", name).redirectErrorStream(true).start().inputStream.bufferedReader()
            .use { it.readText().trim() }.ifEmpty { null }
    } catch (e: Exception) {
        null
    }
}
