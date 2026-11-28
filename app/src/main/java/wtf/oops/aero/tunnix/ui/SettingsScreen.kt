@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import wtf.oops.aero.tunnix.BuildConfig
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.device.Device

@Composable
fun SettingsScreen(actions: AppActions, onPasteCredentials: () -> Unit, onOpenLog: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AccountSection(onPasteCredentials)
        PasswordSection()
        DeviceSection(actions)
        InfoCard(stringResource(R.string.settings_diagnostics), body = null) {
            OutlinedButton(onClick = onOpenLog) { Text(stringResource(R.string.action_view_log)) }
            Text(
                stringResource(
                    R.string.settings_versions,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.GIT_SHA,
                    BuildConfig.TUNNIX_VERSION,
                    BuildConfig.HEV_VERSION,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AccountSection(onPasteCredentials: () -> Unit) {
    val app = LocalContext.current.app
    val account by app.credentials.account.collectAsStateWithLifecycle()
    val quotaProject by app.settings.quotaProject.collectAsStateWithLifecycle()
    var confirmRemove by remember { mutableStateOf(false) }
    var quotaText by rememberSaveable(quotaProject) { mutableStateOf(quotaProject.orEmpty()) }

    InfoCard(stringResource(R.string.settings_account), body = null) {
        val current = account
        if (current == null) {
            Text(stringResource(R.string.credentials_body), style = MaterialTheme.typography.bodyMedium)
            CredentialsButtons(onPaste = onPasteCredentials)
            return@InfoCard
        }
        Text(current.email ?: stringResource(R.string.settings_account_signed_in), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.settings_account_client, current.clientId.substringBefore('.').takeLast(12)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.settings_replace), style = MaterialTheme.typography.labelLarge)
        CredentialsButtons(onPaste = onPasteCredentials)
        TextButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.settings_remove)) }

        Text(stringResource(R.string.settings_quota), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.settings_quota_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        current.quotaProjectInFile?.let {
            Text(stringResource(R.string.settings_quota_from_file, it), style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = quotaText,
                onValueChange = { quotaText = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_quota)) },
            )
            TextButton(
                onClick = { app.settings.setQuotaProject(quotaText) },
                enabled = quotaText.trim() != quotaProject.orEmpty(),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            text = { Text(stringResource(R.string.settings_remove_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    app.credentials.clear()
                    confirmRemove = false
                }) { Text(stringResource(R.string.settings_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * By default the app adopts whatever password the Cloud Shell server has (tunnix's default for a
 * new one), so it works next to tunnix-up unchanged. A custom password is pushed to the server.
 */
@Composable
private fun PasswordSection() {
    val credentials = LocalContext.current.app.credentials
    val custom by credentials.hasCustomPassword.collectAsStateWithLifecycle()
    var editing by rememberSaveable(custom) { mutableStateOf(custom) }
    // Not saveable: a password doesn't belong in saved instance state.
    var password by remember { mutableStateOf("") }
    var visible by rememberSaveable { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val valid = password.length >= 8 && password.none { it == '\n' || it == '\r' }

    InfoCard(stringResource(R.string.settings_password), body = null) {
        PasswordChoice(
            selected = !editing,
            title = stringResource(R.string.settings_password_server),
            body = stringResource(R.string.settings_password_server_body),
        ) {
            editing = false
            if (custom) credentials.setCustomPassword(null)
        }
        PasswordChoice(
            selected = editing,
            title = stringResource(R.string.settings_password_custom),
            body = stringResource(R.string.settings_password_custom_body),
        ) { editing = true }
        if (editing) {
            OutlinedTextField(
                value = password,
                onValueChange = {
                    password = it
                    saved = false
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.settings_password_field)) },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    TextButton(onClick = { visible = !visible }) {
                        Text(stringResource(if (visible) R.string.settings_password_hide else R.string.settings_password_show))
                    }
                },
                isError = password.isNotEmpty() && !valid,
                supportingText = {
                    Text(stringResource(if (saved) R.string.settings_password_saved else R.string.settings_password_short))
                },
            )
            Button(
                onClick = {
                    credentials.setCustomPassword(password)
                    password = ""
                    saved = true
                },
                enabled = valid,
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
}

@Composable
private fun PasswordChoice(selected: Boolean, title: String, body: String, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DeviceSection(actions: AppActions) {
    val context = LocalContext.current
    val resumed = resumeCount()
    val battery = remember(resumed) { Device.batteryUnrestricted(context) }
    val autostart = remember(resumed) { Device.autostartAllowed(context) }
    // The app-level switch, which covers the Android 13+ permission and older phones' setting alike.
    val notifications = remember(resumed) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    InfoCard(stringResource(R.string.settings_device), Device.describe()) {
        SettingRow(
            stringResource(R.string.settings_notifications),
            stringResource(if (notifications) R.string.setting_on else R.string.setting_off),
            stringResource(R.string.action_open),
        ) {
            actions.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
        if (Device.isXiaomi) {
            HyperOsSettings(actions, battery, autostart)
        } else {
            SettingRow(
                stringResource(R.string.hyperos_battery),
                stringResource(if (battery) R.string.setting_on else R.string.setting_off),
                stringResource(R.string.action_allow),
            ) { actions.open(Device.batterySettings(context)) }
        }
    }
}
