@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import android.content.ClipboardManager
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.data.CredentialsImport

/** "Choose file" and "Paste JSON", with what came of the last attempt underneath. */
@Composable
fun CredentialsButtons(onPaste: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<CredentialsImport.Outcome?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                outcome = CredentialsImport.fromUri(context, uri)
                busy = false
            }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Any type: file managers rarely label a .json file as JSON.
            Button(onClick = { pick.launch(arrayOf("*/*")) }, enabled = !busy) {
                Text(stringResource(R.string.credentials_choose_file))
            }
            OutlinedButton(onClick = onPaste, enabled = !busy) {
                Text(stringResource(R.string.credentials_paste))
            }
        }
        ImportProgress(busy, outcome)
    }
}

@Composable
private fun ImportProgress(busy: Boolean, outcome: CredentialsImport.Outcome?) {
    if (busy) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.credentials_checking), style = MaterialTheme.typography.bodySmall)
        }
    } else if (outcome != null) {
        Text(
            outcome.message,
            style = MaterialTheme.typography.bodySmall,
            color = if (outcome.saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * Where to paste the contents of application_default_credentials.json. The text holds a refresh
 * token, so it never goes into saved state, and the page can't be screenshotted or shown in the
 * recent-apps preview.
 */
@Composable
fun PasteCredentialsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<CredentialsImport.Outcome?>(null) }
    PageScaffold(title = stringResource(R.string.credentials_paste_title), onBack = onBack) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.credentials_body), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.credentials_paste_hint)) },
                minLines = 8,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.let { text = it.toString() }
                }) {
                    Text(stringResource(R.string.credentials_paste_clipboard))
                }
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            val result = CredentialsImport.fromText(context, text)
                            outcome = result
                            busy = false
                            if (result.saved) onBack()
                        }
                    },
                    enabled = !busy && text.isNotBlank(),
                ) {
                    Text(stringResource(R.string.credentials_import))
                }
            }
            ImportProgress(busy, outcome)
            Text(
                stringResource(R.string.credentials_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
        }
    }
}
