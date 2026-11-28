@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import wtf.oops.aero.tunnix.R

/** What the UI asks of the activity, which owns the VPN permission flow and starting other screens. */
class AppActions(
    val connect: () -> Unit,
    val disconnect: () -> Unit,
    val applyRouting: () -> Unit,
    val open: (Intent) -> Unit,
)

enum class Tab(@StringRes val label: Int) {
    CONNECT(R.string.tab_connect),
    APPS(R.string.tab_apps),
    SITES(R.string.tab_sites),
    SETTINGS(R.string.tab_settings),
}

/** Full-screen pages shown over the tabs. */
private enum class Page { LOG, PASTE_CREDENTIALS, ADD_NETWORK }

@Composable
fun TunnixApp(actions: AppActions) {
    var tab by rememberSaveable { mutableStateOf(Tab.CONNECT) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    BackHandler(enabled = page != null) { page = null }
    val close = { page = null }
    when (page) {
        Page.LOG -> LogPage(onBack = close)
        Page.PASTE_CREDENTIALS -> PasteCredentialsPage(onBack = close)
        Page.ADD_NETWORK -> NetworkEditorPage(onBack = close)
        null -> Scaffold(
            topBar = {
                TopAppBar(title = { Text(stringResource(if (tab == Tab.CONNECT) R.string.app_name else tab.label)) })
            },
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item,
                            onClick = { tab = item },
                            icon = { TabIcon(item) },
                            label = { Text(stringResource(item.label)) },
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (tab) {
                    Tab.CONNECT -> HomeScreen(
                        actions = actions,
                        onPasteCredentials = { page = Page.PASTE_CREDENTIALS },
                        onOpenTab = { tab = it },
                        onOpenLog = { page = Page.LOG },
                    )
                    Tab.APPS -> AppsScreen()
                    Tab.SITES -> SitesScreen(onAddNetwork = { page = Page.ADD_NETWORK })
                    Tab.SETTINGS -> SettingsScreen(
                        actions = actions,
                        onPasteCredentials = { page = Page.PASTE_CREDENTIALS },
                        onOpenLog = { page = Page.LOG },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabIcon(tab: Tab) {
    when (tab) {
        Tab.CONNECT -> Icon(painterResource(R.drawable.ic_power), contentDescription = null)
        Tab.APPS -> Icon(painterResource(R.drawable.ic_apps), contentDescription = null)
        Tab.SITES -> Icon(painterResource(R.drawable.ic_public), contentDescription = null)
        Tab.SETTINGS -> Icon(Icons.Default.Settings, contentDescription = null)
    }
}

/** A page with a back arrow; [actions] go at the end of its top bar. */
@Composable
fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = actions,
            )
        },
        content = content,
    )
}
