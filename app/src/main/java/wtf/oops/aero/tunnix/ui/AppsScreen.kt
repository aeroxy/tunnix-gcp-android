@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import android.content.Context
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.core.AppMode
import wtf.oops.aero.tunnix.device.Device
import wtf.oops.aero.tunnix.device.InstalledApp
import wtf.oops.aero.tunnix.device.InstalledApps

@Composable
fun AppsScreen() {
    val context = LocalContext.current
    val settings = context.app.settings
    val routing by settings.routing.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    val resumed = resumeCount()
    val permissionMissing = remember(resumed) { Device.installedAppsPermissionMissing(context) }
    // Reloaded on every return to the screen (an app may have been installed meanwhile), keeping the
    // old list on screen until the new one is ready.
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    LaunchedEffect(resumed) { apps = InstalledApps.load(context) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.apps_title), style = MaterialTheme.typography.titleMedium)
                ModeSelector(
                    listOf(
                        AppMode.ALL to stringResource(R.string.apps_mode_all),
                        AppMode.ONLY to stringResource(R.string.apps_mode_only),
                        AppMode.EXCEPT to stringResource(R.string.apps_mode_except),
                    ),
                    selected = routing.appMode,
                    onSelect = { mode -> settings.updateRouting { it.copy(appMode = mode) } },
                )
                Text(
                    stringResource(
                        when (routing.appMode) {
                            AppMode.ALL -> R.string.apps_mode_all_body
                            AppMode.ONLY -> R.string.apps_mode_only_body
                            AppMode.EXCEPT -> R.string.apps_mode_except_body
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.apps_udp_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (routing.appMode == AppMode.ALL) return@LazyColumn

        if (permissionMissing) {
            item {
                InfoCard(stringResource(R.string.apps_permission_title), stringResource(R.string.apps_permission_body)) {
                    Button(onClick = { askPermission.launch(Device.GET_INSTALLED_APPS) }) { Text(stringResource(R.string.action_allow)) }
                }
            }
        }
        item {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.apps_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = showSystem,
                        onClick = { showSystem = !showSystem },
                        label = { Text(stringResource(R.string.apps_show_system)) },
                    )
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.apps_selected, routing.apps.size), style = MaterialTheme.typography.bodyMedium)
                    TextButton(
                        onClick = { settings.updateRouting { it.copy(apps = emptySet()) } },
                        enabled = routing.apps.isNotEmpty(),
                    ) { Text(stringResource(R.string.apps_clear)) }
                }
            }
        }
        val list = apps
        if (list == null) {
            item { Text(stringResource(R.string.apps_loading), Modifier.padding(vertical = 16.dp)) }
            return@LazyColumn
        }
        val shown = list.filter { app ->
            (showSystem || app.hasLauncherIcon || app.packageName in routing.apps) &&
                (query.isBlank() || app.label.contains(query, ignoreCase = true) || app.packageName.contains(query, ignoreCase = true))
        }
        if (shown.isEmpty()) item { Text(stringResource(R.string.apps_none_found), Modifier.padding(vertical = 16.dp)) }
        items(shown, key = { it.packageName }) { app ->
            AppRow(app, checked = app.packageName in routing.apps) { checked ->
                settings.updateRouting {
                    it.copy(apps = if (checked) it.apps + app.packageName else it.apps - app.packageName)
                }
            }
        }
    }
}

@Composable
private fun AppRow(app: InstalledApp, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { 40.dp.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, app.packageName) {
        value = withContext(Dispatchers.IO) { AppIcons.load(context, app.packageName, sizePx) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val bitmap = icon
        if (bitmap != null) Image(bitmap, contentDescription = null, modifier = Modifier.size(40.dp)) else Spacer(Modifier.size(40.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Checkbox(checked = checked, onCheckedChange = null)
    }
}

/** App icons, decoded once: scrolling back through the list shouldn't decode them again. */
private object AppIcons {
    private val cache = LruCache<String, ImageBitmap>(256)

    fun load(context: Context, packageName: String, sizePx: Int): ImageBitmap? =
        cache.get(packageName) ?: InstalledApps.icon(context, packageName, sizePx)?.also { cache.put(packageName, it) }
}
