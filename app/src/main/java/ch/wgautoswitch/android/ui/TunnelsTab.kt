package ch.wgautoswitch.android.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
    fun startTunnel(name: String)
    fun makeDefault(name: String)
    fun edit(name: String)
    fun delete(name: String)
}

/**
 * Tunnel list (A11): state, counters of the running tunnel (only fetched while this tab
 * is visible), start this tunnel, default, edit, delete, import.
 */
fun LazyListScope.tunnelsTab(
    names: Set<String>,
    defaultTunnel: String?,
    snapshot: Engine.Snapshot?,
    stats: TunnelStats?,
    actions: TunnelActions,
) {
    item(key = "tunnels-title") { SectionTitle(stringResource(R.string.tunnels_title)) }
    if (names.isEmpty()) {
        item(key = "tunnels-empty") { Hint(stringResource(R.string.tunnels_empty), warn = false) }
    }
    items(names.toList(), key = { "tunnel-$it" }) { name ->
        val active = snapshot?.current == Target.ON && snapshot.tunnel == name
        TunnelCard(
            name = name,
            isDefault = name == defaultTunnel,
            active = active,
            canStart = snapshot != null && !active,
            stats = stats?.takeIf { active && it.tunnel == name },
            actions = actions,
        )
    }
    item(key = "tunnels-actions") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = actions::importFile, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_import_file))
            }
            OutlinedButton(onClick = actions::importClipboard, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_import_clipboard))
            }
        }
    }
}

@Composable
private fun TunnelCard(
    name: String,
    isDefault: Boolean,
    active: Boolean,
    canStart: Boolean,
    stats: TunnelStats?,
    actions: TunnelActions,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val sc = WgasTheme.state
    val ctx = LocalContext.current

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) Chip(stringResource(R.string.tunnel_active), sc.on, sc.onOn)
                if (isDefault) Chip(stringResource(R.string.tunnel_default), sc.offSurface, sc.offOnSurface)
            }
            if (stats != null) {
                Property(stringResource(R.string.stats_received), Formatter.formatShortFileSize(ctx, stats.rxBytes))
                Property(stringResource(R.string.stats_sent), Formatter.formatShortFileSize(ctx, stats.txBytes))
                Property(
                    stringResource(R.string.stats_handshake),
                    stats.lastHandshakeMillis?.let {
                        DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS).toString()
                    } ?: stringResource(R.string.stats_handshake_never),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                if (canStart) {
                    TextButton(onClick = { actions.startTunnel(name) }) { Text(stringResource(R.string.action_start_tunnel)) }
                }
                if (!isDefault) {
                    TextButton(onClick = { actions.makeDefault(name) }) { Text(stringResource(R.string.action_make_default)) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { actions.edit(name) }) { Text(stringResource(R.string.action_edit)) }
                TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.action_delete)) }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.confirm_delete_tunnel_title, name)) },
            text = { Text(stringResource(R.string.confirm_delete_tunnel_text)) },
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
