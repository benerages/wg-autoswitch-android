package ch.wgautoswitch.android.ui

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.ApLearner
import ch.wgautoswitch.decide.ApGroup
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.WifiBand
import kotlinx.coroutines.delay

/** Shown when saving a Wi-Fi trust rule and a foreground scan finds additional bands or APs. */
data class ApPickerState(
    val rule: Rule,
    val groups: List<ApGroup>,
)

@Composable
internal fun ApPickerDialog(
    state: ApPickerState,
    onConfirm: (Set<Mac>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(state) { mutableStateOf(state.groups.map { it.mac }.toSet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ap_picker_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.ap_picker_text, state.rule.ssid.orEmpty()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                for (g in state.groups) {
                    val checked = g.mac in selected
                    val bandsText = bandsLabel(g.bands)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { on -> selected = if (on) selected + g.mac else selected - g.mac },
                            ),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Column(Modifier.padding(start = 10.dp)) {
                            Text(bssidText(g.mac), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            if (bandsText != null) {
                                Text(bandsText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** Shown during tunnel import when the configuration sets a positive PersistentKeepalive. */
data class KeepaliveImportState(
    val seconds: Int,
)

@Composable
internal fun KeepaliveImportDialog(
    state: KeepaliveImportState,
    onConfirm: (removeKeepalive: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val res = LocalResources.current
    var removeKeepalive by remember(state) { mutableStateOf(true) }
    val perHour = (3600 / state.seconds.coerceAtLeast(1)).coerceAtLeast(1)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keepalive_import_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    res.getQuantityString(R.plurals.warn_keepalive, perHour, state.seconds, perHour),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.keepalive_import_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = removeKeepalive,
                            role = Role.Checkbox,
                            onValueChange = { removeKeepalive = it },
                        ),
                ) {
                    Checkbox(checked = removeKeepalive, onCheckedChange = null)
                    Text(
                        stringResource(R.string.keepalive_import_remove),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(removeKeepalive) }) {
                Text(stringResource(R.string.action_import))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/** Active 10-minute AP learning banner shown on the Status and Rules tabs. */
@Composable
internal fun LearningBanner(
    session: ApLearner.Session,
    visible: Boolean,
    onScanNow: () -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
) {
    val res = LocalResources.current
    val reduceMotion = rememberReduceMotion()
    var nowElapsed by remember(session.endsAtElapsedMs) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var scanNonce by remember(session.endsAtElapsedMs) { mutableIntStateOf(0) }
    var scanning by remember(session.endsAtElapsedMs) { mutableStateOf(false) }
    var scanResult by remember(session.endsAtElapsedMs) { mutableStateOf<Int?>(null) }
    val latestFound by rememberUpdatedState(session.found.size)
    val scanAction by rememberUpdatedState(onScanNow)

    LaunchedEffect(visible, session.endsAtElapsedMs, session.expired) {
        while (visible && !session.expired && SystemClock.elapsedRealtime() < session.endsAtElapsedMs) {
            nowElapsed = SystemClock.elapsedRealtime()
            scanAction()
            delay(15_000)
        }
        nowElapsed = SystemClock.elapsedRealtime()
    }
    LaunchedEffect(scanNonce) {
        if (scanNonce == 0) return@LaunchedEffect
        val before = latestFound
        scanning = true
        scanResult = null
        scanAction()
        delay(900)
        scanAction()
        delay(300)
        scanning = false
        scanResult = (latestFound - before).coerceAtLeast(0)
    }
    val remainingMs = (session.endsAtElapsedMs - nowElapsed).coerceAtLeast(0)
    val expired = session.expired || remainingMs == 0L
    val remMin = ((remainingMs + 59_999) / 60_000).toInt().coerceAtLeast(1)

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(R.string.learn_title, session.ruleName),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (!expired) {
                if (scanning && !reduceMotion) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { (remainingMs.toFloat() / ApLearner.DEFAULT_DURATION_MS).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Text(
                if (expired) {
                    stringResource(R.string.learn_expired)
                } else {
                    res.getQuantityString(R.plurals.learn_active_for, remMin, remMin)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (session.found.isEmpty()) {
                Text(stringResource(R.string.learn_none_yet), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    session.found.map { bssidText(it) }.joinToString("\n"),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
            val added = scanResult
            if (!scanning && added != null) {
                Text(
                    if (added == 0) {
                        stringResource(R.string.learn_scan_none)
                    } else {
                        res.getQuantityString(R.plurals.learn_scan_found, added, added)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (added > 0) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            ButtonFlow {
                if (!expired) {
                    OutlinedButton(
                        onClick = { if (!scanning) scanNonce++ },
                        enabled = !scanning,
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (scanning) {
                            if (!reduceMotion) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.action_scanning))
                        } else {
                            Text(stringResource(R.string.action_scan_now))
                        }
                    }
                }
                Button(
                    onClick = onApply,
                    enabled = session.found.isNotEmpty(),
                    contentPadding = CompactButtonPadding,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.action_apply_learned, session.found.size))
                }
            }
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }
}

@Composable
private fun bandsLabel(bands: Set<WifiBand>): String? {
    if (bands.isEmpty()) return null
    return bands.map {
        stringResource(
            when (it) {
                WifiBand.GHZ_2_4 -> R.string.band_2_4
                WifiBand.GHZ_5 -> R.string.band_5
                WifiBand.GHZ_6 -> R.string.band_6
            },
        )
    }.joinToString(" · ")
}
