@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import wtf.oops.aero.tunnix.BuildConfig
import wtf.oops.aero.tunnix.EventLog
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.device.Device
import java.io.File

/** What happened, newest last, for testers to read or share. Secrets are already redacted. */
@Composable
fun LogPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val lines by EventLog.lines.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    PageScaffold(
        title = stringResource(R.string.log_title),
        onBack = onBack,
        actions = {
            IconButton(onClick = { share(context, lines) }) {
                Icon(Icons.Default.Share, contentDescription = stringResource(R.string.log_share))
            }
            IconButton(onClick = { EventLog.clear() }) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.log_clear))
            }
        },
    ) { padding ->
        if (lines.isEmpty()) {
            Text(stringResource(R.string.log_empty), Modifier.padding(padding).padding(16.dp))
        } else {
            SelectionContainer(Modifier.padding(padding)) {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(12.dp)) {
                    items(lines) { line ->
                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                }
            }
        }
    }
}

private fun share(context: Context, lines: List<String>) {
    val hevLog = File(context.cacheDir, "hev.log").takeIf { it.exists() }?.readLines()?.takeLast(50).orEmpty()
    val text = buildString {
        appendLine("Tunnix ${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA}), tunnix ${BuildConfig.TUNNIX_VERSION}")
        appendLine(Device.describe())
        appendLine()
        lines.forEach { appendLine(it) }
        if (hevLog.isNotEmpty()) {
            appendLine()
            appendLine("hev-socks5-tunnel:")
            hevLog.forEach { appendLine(it) }
        }
    }
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}
