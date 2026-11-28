package wtf.oops.aero.tunnix.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import wtf.oops.aero.tunnix.core.AppMode
import wtf.oops.aero.tunnix.core.Cidr
import wtf.oops.aero.tunnix.core.DestinationMode
import wtf.oops.aero.tunnix.core.HostRule
import wtf.oops.aero.tunnix.core.RoutePolicy

/** Which apps and destinations use the tunnel. */
data class Routing(
    val appMode: AppMode = AppMode.ALL,
    val apps: Set<String> = emptySet(),
    val destinationMode: DestinationMode = DestinationMode.ALL,
    val hosts: List<HostRule> = emptyList(),
    val networks: List<Cidr> = emptyList(),
    val keepLocalDirect: Boolean = true,
) {
    fun policy(): RoutePolicy = RoutePolicy(destinationMode, hosts, networks, keepLocalDirect)
}

/** Settings people choose in the app. Secrets live in [CredentialStore] instead. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _routing = MutableStateFlow(readRouting())
    val routing: StateFlow<Routing> = _routing.asStateFlow()

    private val _quotaProject = MutableStateFlow(prefs.getString(KEY_QUOTA_PROJECT, null))

    /** Overrides the ADC file's quota_project_id; only some sign-ins need one. */
    val quotaProject: StateFlow<String?> = _quotaProject.asStateFlow()

    @Synchronized
    fun updateRouting(change: (Routing) -> Routing) {
        val next = change(_routing.value)
        prefs.edit {
            putString(KEY_APP_MODE, next.appMode.name)
            putStringSet(KEY_APPS, next.apps)
            putString(KEY_DESTINATION_MODE, next.destinationMode.name)
            putString(KEY_HOSTS, next.hosts.joinToString("\n") { it.encode() })
            putString(KEY_NETWORKS, next.networks.joinToString("\n"))
            putBoolean(KEY_KEEP_LOCAL_DIRECT, next.keepLocalDirect)
        }
        _routing.value = next
    }

    fun setQuotaProject(project: String?) {
        val value = project?.trim()?.ifEmpty { null }
        prefs.edit { putString(KEY_QUOTA_PROJECT, value) }
        _quotaProject.value = value
    }

    private fun readRouting(): Routing = Routing(
        appMode = enumOr(prefs.getString(KEY_APP_MODE, null), AppMode.ALL),
        apps = prefs.getStringSet(KEY_APPS, null).orEmpty().toSet(),
        destinationMode = enumOr(prefs.getString(KEY_DESTINATION_MODE, null), DestinationMode.ALL),
        // Distinct: the lists key the UI's rows, which must be unique.
        hosts = prefs.getString(KEY_HOSTS, null).orEmpty().lines().mapNotNull { HostRule.decode(it) }.distinct(),
        networks = prefs.getString(KEY_NETWORKS, null).orEmpty().lines().mapNotNull { Cidr.parse(it) }.distinct(),
        keepLocalDirect = prefs.getBoolean(KEY_KEEP_LOCAL_DIRECT, true),
    )

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default

    private companion object {
        const val KEY_APP_MODE = "app_mode"
        const val KEY_APPS = "apps"
        const val KEY_DESTINATION_MODE = "destination_mode"
        const val KEY_HOSTS = "hosts"
        const val KEY_NETWORKS = "networks"
        const val KEY_KEEP_LOCAL_DIRECT = "keep_local_direct"
        const val KEY_QUOTA_PROJECT = "quota_project"
    }
}
