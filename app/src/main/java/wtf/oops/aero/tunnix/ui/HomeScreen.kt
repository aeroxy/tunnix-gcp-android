@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.core.AppMode
import wtf.oops.aero.tunnix.core.DestinationMode
import wtf.oops.aero.tunnix.data.Routing
import wtf.oops.aero.tunnix.device.Device
import wtf.oops.aero.tunnix.tunnel.Problem
import wtf.oops.aero.tunnix.tunnel.Step
import wtf.oops.aero.tunnix.tunnel.TunnelState
import wtf.oops.aero.tunnix.tunnel.TunnelStatus
import wtf.oops.aero.tunnix.tunnel.stepLabel
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(
    actions: AppActions,
    onPasteCredentials: () -> Unit,
    onOpenTab: (Tab) -> Unit,
    onOpenLog: () -> Unit,
) {
    val app = LocalContext.current.app
    val state by TunnelStatus.state.collectAsStateWithLifecycle()
    val applied by TunnelStatus.applied.collectAsStateWithLifecycle()
    val account by app.credentials.account.collectAsStateWithLifecycle()
    val routing by app.settings.routing.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (account == null) {
            InfoCard(stringResource(R.string.credentials_title), stringResource(R.string.credentials_body)) {
                CredentialsButtons(onPaste = onPasteCredentials)
                CredentialsHelp()
            }
        }
        StatusCard(state, canConnect = account != null, actions)
        (state as? TunnelState.Failed)?.let { failed ->
            ProblemCard(failed, actions, onPasteCredentials, onOpenTab, onOpenLog)
        }
        val current = applied
        if (current != null && current != routing) {
            InfoCard(
                stringResource(R.string.pending_title),
                stringResource(R.string.pending_body),
                container = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Button(onClick = actions.applyRouting) { Text(stringResource(R.string.pending_apply)) }
            }
        }
        SummaryCard(routing, onOpenTab)
        PrivateDnsCard(routing, actions)
        if (Device.isXiaomi) HyperOsCard(actions)
    }
}

@Composable
private fun CredentialsHelp() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, contentPadding = PaddingValues(0.dp)) {
        Text(stringResource(R.string.credentials_help_title))
    }
    if (open) {
        Text(
            stringResource(R.string.credentials_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusCard(state: TunnelState, canConnect: Boolean, actions: AppActions) {
    // A blocking failure leaves the VPN on, so the button stays "on" and disconnects.
    val on = state is TunnelState.Connecting || state is TunnelState.Connected || state is TunnelState.Reconnecting ||
        (state is TunnelState.Failed && state.blocking)
    val busy = state is TunnelState.Connecting || state is TunnelState.Reconnecting
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PowerButton(on, busy, enabled = on || canConnect) {
                if (on) actions.disconnect() else actions.connect()
            }
            Text(stringResource(statusTitle(state)), style = MaterialTheme.typography.headlineSmall)
            val detail = when (state) {
                is TunnelState.Off -> stringResource(R.string.status_off_hint)
                is TunnelState.Connecting -> stringResource(stepLabel(state.step))
                is TunnelState.Connected -> stringResource(R.string.status_connected_via, state.exitIp)
                is TunnelState.Reconnecting -> state.reason
                is TunnelState.Failed -> null // The problem card says what went wrong.
            }
            if (detail != null) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            when (state) {
                is TunnelState.Connecting -> StepList(state.step)
                is TunnelState.Connected -> ConnectedDetails(state)
                is TunnelState.Reconnecting -> Text(
                    stringResource(R.string.reconnect_attempt, state.attempt),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
                else -> Unit
            }
        }
    }
}

private fun statusTitle(state: TunnelState): Int = when (state) {
    is TunnelState.Off -> R.string.status_off
    is TunnelState.Connecting -> R.string.status_connecting
    is TunnelState.Connected -> R.string.status_connected
    is TunnelState.Reconnecting -> R.string.status_reconnecting
    is TunnelState.Failed -> if (state.blocking) R.string.status_blocked else R.string.status_failed
}

@Composable
private fun PowerButton(on: Boolean, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
        if (busy) CircularProgressIndicator(Modifier.fillMaxSize(), strokeWidth = 3.dp)
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = if (on) colors.primary else colors.surfaceVariant,
            contentColor = if (on) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier.size(112.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_power),
                    contentDescription = stringResource(if (on) R.string.action_disconnect else R.string.action_connect),
                    modifier = Modifier.size(48.dp),
                )
            }
        }
    }
}

@Composable
private fun StepList(current: Step) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Step.entries.forEach { step ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    step.ordinal < current.ordinal -> Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    step == current -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else -> Box(Modifier.size(20.dp).border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(stepLabel(step)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (step.ordinal > current.ordinal) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ConnectedDetails(state: TunnelState.Connected) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Detail(stringResource(R.string.detail_exit_ip), state.exitIp)
        Detail(stringResource(R.string.detail_cloud_shell), state.host.substringBefore('.'))
        Detail(stringResource(R.string.detail_since), DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(state.since)))
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What went wrong, and the one thing most likely to fix it. */
@Composable
private fun ProblemCard(
    failed: TunnelState.Failed,
    actions: AppActions,
    onPasteCredentials: () -> Unit,
    onOpenTab: (Tab) -> Unit,
    onOpenLog: () -> Unit,
) {
    InfoCard(
        stringResource(if (failed.blocking) R.string.status_blocked else R.string.status_failed),
        failed.message,
        container = MaterialTheme.colorScheme.errorContainer,
    ) {
        if (failed.blocking) {
            Text(stringResource(R.string.status_blocked_body), style = MaterialTheme.typography.bodySmall)
        }
        when (failed.problem) {
            Problem.NO_CREDENTIALS, Problem.CREDENTIALS_REJECTED -> CredentialsButtons(onPaste = onPasteCredentials)
            Problem.QUOTA_PROJECT -> Button(onClick = { onOpenTab(Tab.SETTINGS) }) { Text(stringResource(R.string.action_set_quota)) }
            Problem.ACCOUNT_UNVERIFIED -> Button(onClick = {
                failed.link?.let { actions.open(Intent(Intent.ACTION_VIEW, Uri.parse(it))) }
            }) { Text(stringResource(R.string.action_verify)) }
            Problem.SETTINGS -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onOpenTab(Tab.APPS) }) { Text(stringResource(R.string.action_review_apps)) }
                OutlinedButton(onClick = { onOpenTab(Tab.SITES) }) { Text(stringResource(R.string.action_review_sites)) }
            }
            else -> Unit
        }
        // Retrying while the VPN is up asks the running service to rebuild the tunnel now.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.connect) { Text(stringResource(R.string.action_retry)) }
            if (failed.blocking) {
                OutlinedButton(onClick = actions.disconnect) { Text(stringResource(R.string.action_disconnect)) }
            }
            OutlinedButton(onClick = onOpenLog) { Text(stringResource(R.string.action_view_log)) }
        }
    }
}

@Composable
private fun SummaryCard(routing: Routing, onOpenTab: (Tab) -> Unit) {
    InfoCard(stringResource(R.string.summary_title), body = null) {
        val apps = when (routing.appMode) {
            AppMode.ALL -> stringResource(R.string.summary_apps_all)
            AppMode.ONLY -> stringResource(R.string.summary_apps_only, routing.apps.size)
            AppMode.EXCEPT -> stringResource(R.string.summary_apps_except, routing.apps.size)
        }
        val sites = when (routing.destinationMode) {
            DestinationMode.ALL -> stringResource(R.string.summary_sites_all)
            DestinationMode.ONLY -> stringResource(R.string.summary_sites_only, routing.hosts.size, routing.networks.size)
            DestinationMode.EXCEPT -> stringResource(R.string.summary_sites_except, routing.hosts.size, routing.networks.size)
        }
        SettingRow(stringResource(R.string.tab_apps), apps, stringResource(R.string.summary_change)) { onOpenTab(Tab.APPS) }
        SettingRow(stringResource(R.string.tab_sites), sites, stringResource(R.string.summary_change)) { onOpenTab(Tab.SITES) }
    }
}

/** Private DNS with a provider name sends lookups past the VPN, so site rules can't work. */
@Composable
private fun PrivateDnsCard(routing: Routing, actions: AppActions) {
    val context = LocalContext.current
    val resumed = resumeCount()
    val hostname = remember(resumed) { Device.privateDnsHostname(context) }
    if (!hostname || routing.destinationMode == DestinationMode.ALL || routing.hosts.isEmpty()) return
    InfoCard(
        stringResource(R.string.private_dns_title),
        stringResource(R.string.private_dns_body),
        container = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        OutlinedButton(onClick = { actions.open(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }) {
            Text(stringResource(R.string.private_dns_open))
        }
    }
}

/** HyperOS kills background apps unless told not to; shown until both switches are set. */
@Composable
private fun HyperOsCard(actions: AppActions) {
    val context = LocalContext.current
    val resumed = resumeCount()
    val battery = remember(resumed) { Device.batteryUnrestricted(context) }
    val autostart = remember(resumed) { Device.autostartAllowed(context) }
    if (battery && autostart == true) return
    InfoCard(stringResource(R.string.hyperos_title), stringResource(R.string.hyperos_body)) {
        HyperOsSettings(actions, battery, autostart)
    }
}

@Composable
fun HyperOsSettings(actions: AppActions, battery: Boolean, autostart: Boolean?) {
    val context = LocalContext.current
    SettingRow(
        stringResource(R.string.hyperos_autostart),
        stringResource(
            when (autostart) {
                true -> R.string.setting_on
                false -> R.string.setting_off
                null -> R.string.setting_unknown
            },
        ),
        stringResource(R.string.action_open),
    ) { actions.open(Device.autostartSettings(context)) }
    SettingRow(
        stringResource(R.string.hyperos_battery),
        stringResource(if (battery) R.string.setting_on else R.string.setting_off),
        stringResource(R.string.action_allow),
    ) { actions.open(Device.batterySettings(context)) }
    Text(
        stringResource(R.string.hyperos_lock),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
