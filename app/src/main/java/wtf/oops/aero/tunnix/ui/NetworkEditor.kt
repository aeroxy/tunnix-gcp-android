@file:OptIn(ExperimentalMaterial3Api::class)

package wtf.oops.aero.tunnix.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import wtf.oops.aero.tunnix.R
import wtf.oops.aero.tunnix.app
import wtf.oops.aero.tunnix.core.Cidr
import wtf.oops.aero.tunnix.core.Networks
import kotlin.math.roundToInt

/**
 * Adding an address range, explained for people who have never heard of subnets: which parts of
 * the address are fixed and which can vary, where the range starts and ends, how big it is in
 * everyday terms, and what kind of addresses they are.
 */
@Composable
fun NetworkEditorPage(onBack: () -> Unit) {
    val settings = LocalContext.current.app.settings
    val routing by settings.routing.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    var chosenPrefix by rememberSaveable { mutableIntStateOf(32) }

    // "a.b.c.d/n" typed in full sets the size too; a size that isn't a number in range is an error,
    // never quietly replaced by another one.
    val slash = text.indexOf('/')
    val addressPart = (if (slash >= 0) text.substring(0, slash) else text).trim()
    val raw = remember(addressPart) { Cidr.parseAddress(addressPart) }
    val bits = (raw?.size ?: 4) * 8
    val typedPrefix = if (slash >= 0) text.substring(slash + 1).trim().toIntOrNull()?.takeIf { it in 0..bits } else null
    val badPrefix = slash >= 0 && typedPrefix == null
    val prefix = (typedPrefix ?: chosenPrefix).coerceIn(0, bits)
    val network = raw?.takeIf { !badPrefix }?.let { Cidr.of(it, prefix) }
    val invalid = (addressPart.isNotEmpty() && raw == null) || badPrefix

    // A new kind of address (IPv4 or IPv6) starts as just that one address, the smallest range there
    // is. The family is saved too, so a restored editor (after rotating) keeps the chosen size.
    var family by rememberSaveable { mutableIntStateOf(0) }
    val size = raw?.size ?: 0
    LaunchedEffect(size) {
        if (size != 0 && size != family) {
            family = size
            chosenPrefix = size * 8
        }
    }

    PageScaffold(title = stringResource(R.string.network_title), onBack = onBack) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.network_address)) },
                placeholder = { Text(stringResource(R.string.network_address_hint)) },
                singleLine = true,
                isError = invalid,
                supportingText = if (invalid) {
                    {
                        Text(
                            if (badPrefix) stringResource(R.string.network_invalid_prefix, bits) else stringResource(R.string.network_invalid),
                        )
                    }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            )

            Text(stringResource(R.string.network_size), style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Slider(
                    value = prefix.toFloat(),
                    onValueChange = {
                        chosenPrefix = it.roundToInt()
                        if (slash >= 0) text = addressPart
                    },
                    valueRange = 0f..bits.toFloat(),
                    steps = bits - 1,
                    modifier = Modifier.weight(1f),
                )
                Text("/$prefix", Modifier.width(56.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets(bits).forEach { (size, label) ->
                    FilterChip(
                        selected = prefix == size,
                        onClick = {
                            chosenPrefix = size
                            if (slash >= 0) text = addressPart
                        },
                        label = { Text("${stringResource(label)} /$size") },
                    )
                }
            }

            if (network != null) Explanation(network, typed = raw, routing.networks)

            Button(
                onClick = {
                    if (network != null) settings.updateRouting { it.copy(networks = (it.networks + network).distinct()) }
                    onBack()
                },
                enabled = network != null && network !in routing.networks,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.network_save))
            }
        }
    }
}

private fun presets(bits: Int): List<Pair<Int, Int>> = if (bits == 32) {
    listOf(32 to R.string.network_preset_one, 24 to R.string.network_preset_small, 16 to R.string.network_preset_large, 8 to R.string.network_preset_huge)
} else {
    listOf(128 to R.string.network_preset_one, 64 to R.string.network_preset_v6_network, 48 to R.string.network_preset_v6_site)
}

@Composable
private fun Explanation(network: Cidr, typed: ByteArray?, existing: List<Cidr>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segments(network)
            BitBar(network.prefix, network.bits)
            Text(stringResource(R.string.network_bits, network.prefix, network.bits), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(R.string.network_from_to, network.addressText, network.lastText),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )
            Text(stringResource(R.string.network_count, addressCount(network)), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(sizeInWords(network)), style = MaterialTheme.typography.bodyMedium)
        }
    }
    val kind = network.kind()
    InfoCard(stringResource(kindTitle(kind)), stringResource(kindBody(kind)), container = MaterialTheme.colorScheme.secondaryContainer)
    val notes = buildList {
        if (typed != null && Cidr.format(typed) != network.addressText) {
            add(stringResource(R.string.network_normalized, Cidr.format(typed), network.addressText))
        }
        if (network.prefix == 0) add(stringResource(R.string.network_everything))
        if (network.overlaps(Networks.FAKE) || network.overlaps(Networks.TUN)) add(stringResource(R.string.network_overlaps_internal))
        if (network in existing) add(stringResource(R.string.network_duplicate))
    }
    notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
}

/** The address split into octets (or IPv6 groups): filled where fixed, outlined where free. */
@Composable
private fun Segments(network: Cidr) {
    val segments = network.segments()
    val rows = if (network.isIpv6) segments.chunked(4) else listOf(segments)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { segment -> SegmentBox(segment, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SegmentBox(segment: Cidr.Segment, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (segment.fixedBits) {
        segment.totalBits -> colors.primary to colors.onPrimary
        0 -> colors.surface to colors.onSurface
        else -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = container,
        contentColor = content,
        border = if (segment.fixedBits == 0) BorderStroke(1.dp, colors.outline) else null,
    ) {
        Text(
            segment.text,
            Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** All the address's bits in a row: the fixed ones filled, the free ones empty. */
@Composable
private fun BitBar(prefix: Int, bits: Int) {
    val fixed = MaterialTheme.colorScheme.primary
    val free = MaterialTheme.colorScheme.surfaceVariant
    val tick = MaterialTheme.colorScheme.outline
    val group = if (bits == 32) 8 else 16
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val cell = size.width / bits
        drawRect(free, size = size)
        drawRect(fixed, size = Size(cell * prefix, size.height))
        for (i in group until bits step group) {
            val x = cell * i
            drawLine(tick, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
        }
    }
}

private fun sizeInWords(network: Cidr): Int {
    val free = network.bits - network.prefix
    if (network.prefix == 0) return R.string.size_everything
    return if (!network.isIpv6) {
        when (free) {
            0 -> R.string.size_v4_one
            in 1..3 -> R.string.size_v4_tiny
            in 4..7 -> R.string.size_v4_small
            8 -> R.string.size_v4_home
            in 9..16 -> R.string.size_v4_large
            in 17..24 -> R.string.size_v4_huge
            else -> R.string.size_v4_giant
        }
    } else {
        when {
            free == 0 -> R.string.size_v6_one
            free < 64 -> R.string.size_v6_part
            free == 64 -> R.string.size_v6_network
            free <= 80 -> R.string.size_v6_site
            else -> R.string.size_v6_provider
        }
    }
}
