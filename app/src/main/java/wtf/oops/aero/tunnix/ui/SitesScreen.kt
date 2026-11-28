@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.core.Cidr
import wtf.oops.aero.tunnix.core.DestinationMode
import wtf.oops.aero.tunnix.core.HostMatch
import wtf.oops.aero.tunnix.core.HostRule
import wtf.oops.aero.tunnix.core.Presets

@Composable
fun SitesScreen(onAddNetwork: () -> Unit) {
    val settings = LocalContext.current.app.settings
    val routing by settings.routing.collectAsStateWithLifecycle()
    var addingWebsite by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.sites_title), style = MaterialTheme.typography.titleMedium)
                ModeSelector(
                    listOf(
                        DestinationMode.ALL to stringResource(R.string.sites_mode_all),
                        DestinationMode.ONLY to stringResource(R.string.sites_mode_only),
                        DestinationMode.EXCEPT to stringResource(R.string.sites_mode_except),
                    ),
                    selected = routing.destinationMode,
                    onSelect = { mode -> settings.updateRouting { it.copy(destinationMode = mode) } },
                )
                Text(
                    stringResource(
                        when (routing.destinationMode) {
                            DestinationMode.ALL -> R.string.sites_mode_all_body
                            DestinationMode.ONLY -> R.string.sites_mode_only_body
                            DestinationMode.EXCEPT -> R.string.sites_mode_except_body
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (routing.destinationMode != DestinationMode.ONLY) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.sites_keep_local), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.sites_keep_local_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = routing.keepLocalDirect,
                        onCheckedChange = { keep -> settings.updateRouting { it.copy(keepLocalDirect = keep) } },
                    )
                }
            }
        }
        if (routing.destinationMode == DestinationMode.ALL) return@LazyColumn

        item { SectionTitle(stringResource(R.string.sites_websites)) }
        if (routing.hosts.isEmpty()) {
            item { Text(stringResource(R.string.sites_websites_empty), style = MaterialTheme.typography.bodyMedium) }
        }
        items(routing.hosts, key = { it.encode() }) { rule ->
            ListItem(
                headlineContent = { Text(rule.value) },
                supportingContent = { Text(ruleDescription(rule)) },
                trailingContent = {
                    IconButton(onClick = { settings.updateRouting { it.copy(hosts = it.hosts - rule) } }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.sites_remove))
                    }
                },
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { addingWebsite = true }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.sites_add_website))
                }
                Text(stringResource(R.string.sites_quick_add), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Presets.all.forEach { preset ->
                        val added = routing.hosts.containsAll(preset.hosts) && routing.networks.containsAll(preset.networks)
                        AssistChip(
                            onClick = {
                                settings.updateRouting {
                                    it.copy(hosts = (it.hosts + preset.hosts).distinct(), networks = (it.networks + preset.networks).distinct())
                                }
                            },
                            label = { Text(preset.name) },
                            enabled = !added,
                            leadingIcon = { Icon(if (added) Icons.Default.Check else Icons.Default.Add, contentDescription = null) },
                        )
                    }
                }
            }
        }

        item { SectionTitle(stringResource(R.string.sites_networks)) }
        if (routing.networks.isEmpty()) {
            item { Text(stringResource(R.string.sites_networks_empty), style = MaterialTheme.typography.bodyMedium) }
        }
        items(routing.networks, key = { it.toString() }) { network ->
            ListItem(
                headlineContent = { Text(network.toString()) },
                supportingContent = {
                    Text(stringResource(R.string.sites_network_summary, addressCount(network), stringResource(kindTitle(network.kind()))))
                },
                trailingContent = {
                    IconButton(onClick = { settings.updateRouting { it.copy(networks = it.networks - network) } }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.sites_remove))
                    }
                },
            )
        }
        item {
            OutlinedButton(onClick = onAddNetwork) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.sites_add_network))
            }
        }
    }

    if (addingWebsite) {
        AddWebsiteDialog(
            onDismiss = { addingWebsite = false },
            onAdd = { rule ->
                settings.updateRouting { it.copy(hosts = (it.hosts + rule).distinct()) }
                addingWebsite = false
            },
        )
    }
}

@Composable
private fun ruleDescription(rule: HostRule): String = when (rule.match) {
    HostMatch.DOMAIN -> stringResource(R.string.sites_rule_domain, rule.value)
    HostMatch.EXACT -> stringResource(R.string.sites_rule_exact, rule.value)
    HostMatch.KEYWORD -> stringResource(R.string.sites_rule_keyword, rule.value)
}

/** Adding a site, with what the entry will and won't cover shown as it's typed. */
@Composable
private fun AddWebsiteDialog(onDismiss: () -> Unit, onAdd: (HostRule) -> Unit) {
    var match by rememberSaveable { mutableStateOf(HostMatch.DOMAIN) }
    var text by rememberSaveable { mutableStateOf("") }
    val rule = remember(match, text) { HostRule.fromInput(match, text) }
    val invalid = text.isNotBlank() && rule == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.website_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HostMatch.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = match == option, role = Role.RadioButton, onClick = { match = option }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = match == option, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(matchLabel(option)), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(4.dp))
                val keyword = match == HostMatch.KEYWORD
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (keyword) R.string.website_label_keyword else R.string.website_label)) },
                    placeholder = { Text(stringResource(if (keyword) R.string.website_placeholder_keyword else R.string.website_placeholder)) },
                    singleLine = true,
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text(stringResource(R.string.website_invalid)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                )
                if (rule != null) {
                    Text(stringResource(R.string.website_matches), style = MaterialTheme.typography.labelLarge)
                    rule.examples().forEach { (name, covered) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (covered) Icons.Default.Check else Icons.Default.Close,
                                contentDescription = stringResource(if (covered) R.string.website_covered else R.string.website_not_covered),
                                tint = if (covered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { rule?.let(onAdd) }, enabled = rule != null) { Text(stringResource(R.string.action_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private fun matchLabel(match: HostMatch): Int = when (match) {
    HostMatch.DOMAIN -> R.string.website_kind_domain
    HostMatch.EXACT -> R.string.website_kind_exact
    HostMatch.KEYWORD -> R.string.website_kind_keyword
}

/** The size of [network] for people: 256, 65,536 or 2^64. */
fun addressCount(network: Cidr): String {
    val hostBits = network.bits - network.prefix
    return if (hostBits <= 48) java.text.NumberFormat.getIntegerInstance().format(network.size) else "2^$hostBits"
}

fun kindTitle(kind: Cidr.Kind): Int = when (kind) {
    Cidr.Kind.EVERYTHING -> R.string.kind_everything
    Cidr.Kind.PRIVATE -> R.string.kind_private
    Cidr.Kind.CARRIER -> R.string.kind_carrier
    Cidr.Kind.LOOPBACK -> R.string.kind_loopback
    Cidr.Kind.LINK_LOCAL -> R.string.kind_link_local
    Cidr.Kind.MULTICAST -> R.string.kind_multicast
    Cidr.Kind.RESERVED -> R.string.kind_reserved
    Cidr.Kind.INTERNAL -> R.string.kind_internal
    Cidr.Kind.PUBLIC -> R.string.kind_public
    Cidr.Kind.MIXED -> R.string.kind_mixed
}

fun kindBody(kind: Cidr.Kind): Int = when (kind) {
    Cidr.Kind.EVERYTHING -> R.string.kind_everything_body
    Cidr.Kind.PRIVATE -> R.string.kind_private_body
    Cidr.Kind.CARRIER -> R.string.kind_carrier_body
    Cidr.Kind.LOOPBACK -> R.string.kind_loopback_body
    Cidr.Kind.LINK_LOCAL -> R.string.kind_link_local_body
    Cidr.Kind.MULTICAST -> R.string.kind_multicast_body
    Cidr.Kind.RESERVED -> R.string.kind_reserved_body
    Cidr.Kind.INTERNAL -> R.string.kind_internal_body
    Cidr.Kind.PUBLIC -> R.string.kind_public_body
    Cidr.Kind.MIXED -> R.string.kind_mixed_body
}
