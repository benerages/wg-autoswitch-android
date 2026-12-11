package ch.wgautoswitch.android.ui

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Target

interface TunnelActions {
    fun importFile()
    fun importClipboard()
    fun importQr()
    /** Manual switch of one tunnel: on = start this tunnel, off = no tunnel. */
    fun switchTunnel(name: String, on: Boolean)
    /** End manual switching. */
    fun auto()
    fun makeDefault(name: String)
    fun edit(name: String)
    fun delete(name: String)
}

/**
 * Tunnel list (A11, design variant A): one switch per tunnel that shows and sets whether
 * this tunnel runs; rarely used actions sit in the ⋮ menu. Counters of the running tunnel
 * are only fetched while this tab is visible.
 */
fun LazyListScope.tunnelsTab(
    names: Set<String>,
    defaultTunnel: String?,
    snapshot: Engine.Snapshot?,
    statsProvider: () -> TunnelStats?,
    actions: TunnelActions,
) {
    item(key = "tunnels-title") { SectionTitle(stringResource(R.string.tunnels_title)) }
    if (snapshot?.manual != null) {
        item(key = "tunnels-manual") { ManualBanner(snapshot, actions::auto) }
    }
    if (names.isEmpty()) {
        item(key = "tunnels-empty") { Hint(stringResource(R.string.tunnels_empty), warn = false) }
    }
    items(names.toList(), key = { "tunnel-$it" }) { name ->
        val running = snapshot?.current == Target.ON && snapshot.tunnel == name
        // Manually started, BLOCK holds until WireGuard is up: show the switch as on already
        val starting = !running && snapshot?.manual == Target.ON && snapshot.pausedUntilElapsedMs == null &&
            (snapshot.manualTunnel ?: defaultTunnel) == name
        val startFailed = starting && snapshot.lastError != null
        TunnelCard(
            name = name,
            isDefault = name == defaultTunnel,
            running = running,
            starting = starting,
            startFailed = startFailed,
            byUser = snapshot?.manual == Target.ON,
            // No service: nothing to switch. Strict mode: a running tunnel cannot be switched off.
            switchEnabled = snapshot != null && !(snapshot.strict && running),
            statsProvider = statsProvider,
            actions = actions,
        )
    }
    if (names.isEmpty()) {
        // First tunnel: the three ways in, QR code (the usual one) first
        item(key = "tunnels-qr") {
            Button(onClick = actions::importQr, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_import_qr))
            }
        }
        item(key = "tunnels-actions") {
            ButtonFlow {
                OutlinedButton(onClick = actions::importFile, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_import_file))
                }
                OutlinedButton(onClick = actions::importClipboard, contentPadding = CompactButtonPadding, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_import_clipboard))
                }
            }
        }
    } else {
        // Later tunnels are rarer: one quiet button, the way in is chosen in a dialog
        item(key = "tunnels-add") { AddTunnelButton(actions) }
    }
}

@Composable
private fun AddTunnelButton(actions: TunnelActions) {
    var choose by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { choose = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.action_add_tunnel))
    }
    if (choose) {
        val pick = { action: () -> Unit ->
            choose = false
            action()
        }
        AlertDialog(
            onDismissRequest = { choose = false },
            title = { Text(stringResource(R.string.action_add_tunnel)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((label, action) in listOf(
                        R.string.action_import_qr to actions::importQr,
                        R.string.action_import_file to actions::importFile,
                        R.string.action_import_clipboard to actions::importClipboard,
                    )) {
                        OutlinedButton(onClick = { pick(action) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(label))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choose = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun TunnelCard(
    name: String,
    isDefault: Boolean,
    running: Boolean,
    starting: Boolean,
    startFailed: Boolean,
    byUser: Boolean,
    switchEnabled: Boolean,
    statsProvider: () -> TunnelStats?,
    actions: TunnelActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val sc = WgasTheme.state
    val switchDesc = stringResource(R.string.tunnel_switch_desc, name)

    // The whole card opens the editor; the switch and the ⋮ menu keep their own actions
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = stringResource(R.string.action_edit)) { actions.edit(name) },
    ) {
        Column(Modifier.padding(start = 18.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isDefault) DefaultBadge()
                    }
                    // Subline only when it says something: running / starting, and what "default"
                    // means. "Off" under every idle tunnel was noise.
                    val status = when {
                        running && byUser -> R.string.tunnel_running_manual
                        running -> R.string.tunnel_running_auto
                        startFailed -> R.string.tunnel_start_failed
                        starting -> R.string.tunnel_starting
                        else -> null
                    }
                    if (status != null) {
                        Text(
                            stringResource(status),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (startFailed) sc.warnOnSurface else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Switch(
                    checked = running || starting,
                    onCheckedChange = { on -> actions.switchTunnel(name, on) },
                    enabled = switchEnabled,
                    modifier = Modifier.semantics { contentDescription = switchDesc },
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(MORE_VERT, contentDescription = stringResource(R.string.action_more, name))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!isDefault) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_make_default)) },
                                onClick = {
                                    menuOpen = false
                                    actions.makeDefault(name)
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_edit)) },
                            onClick = {
                                menuOpen = false
                                actions.edit(name)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete_ellipsis), color = sc.warnOnSurface) },
                            onClick = {
                                menuOpen = false
                                confirmDelete = true
                            },
                        )
                    }
                }
            }
            if (running) {
                TunnelStatsBlock(name, statsProvider)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.confirm_delete_tunnel_title, name)) },
            text = { DialogText(stringResource(R.string.confirm_delete_tunnel_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.delete(name)
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Small "Default" label beside the name; TalkBack reads what it means. */
@Composable
private fun DefaultBadge() {
    val meaning = stringResource(R.string.tunnel_default_hint)
    Text(
        stringResource(R.string.tunnel_default_badge),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.extraSmall)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .semantics { contentDescription = meaning },
    )
}

/** Leaf composable so 1 Hz counter ticks only recompose this block, not the whole tunnel list. */
@Composable
private fun TunnelStatsBlock(name: String, statsProvider: () -> TunnelStats?) {
    val stats = statsProvider()?.takeIf { it.tunnel == name } ?: return
    val ctx = LocalContext.current
    StatsBlock(
        listOf(
            stringResource(R.string.stats_received) to Formatter.formatShortFileSize(ctx, stats.rxBytes),
            stringResource(R.string.stats_sent) to Formatter.formatShortFileSize(ctx, stats.txBytes),
            stringResource(R.string.stats_handshake) to handshakeText(stats.lastHandshakeMillis),
        ),
        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        labelStyle = MaterialTheme.typography.bodySmall,
        valueStyle = MaterialTheme.typography.bodyMedium,
        valueWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(end = 14.dp),
    )
}

/** Three filled dots (⋮); own vector instead of the large material-icons dependency. */
internal val MORE_VERT: ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes(
                "M12,3 a2,2 0 1 1 0,4 a2,2 0 1 1 0,-4 Z M12,10 a2,2 0 1 1 0,4 a2,2 0 1 1 0,-4 Z M12,17 a2,2 0 1 1 0,4 a2,2 0 1 1 0,-4 Z",
            ),
            fill = SolidColor(Color.Black),
        )
        .build()
