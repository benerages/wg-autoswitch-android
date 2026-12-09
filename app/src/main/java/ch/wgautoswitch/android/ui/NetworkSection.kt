package ch.wgautoswitch.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.store.TunnelImport
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Suggestion
import ch.wgautoswitch.decide.Verdict

/** Everything the screen shows; built by MainActivity from the watcher and the stores. */
data class CurrentNetworkState(
    val networks: List<NetworkItem> = emptyList(),
    /** Tunnels that exist; a wanted tunnel outside this set means BLOCK. */
    val tunnels: Set<String> = emptySet(),
    /** rules.json could not be read: code and path for the message, saving disabled. */
    val rulesError: Pair<String, String>? = null,
    val locationGranted: Boolean = false,
    /** false on Android 10/11: the Wi-Fi security type cannot be read. */
    val securityReadable: Boolean = true,
)

data class NetworkItem(val verdict: Verdict, val suggestion: Suggestion)

sealed interface Message {
    data class Saved(val ruleName: String) : Message
    data class AccessPointAdded(val ruleName: String) : Message
    data object SaveFailed : Message
    data class Imported(val tunnel: String, val warnings: List<TunnelImport.Warning>) : Message
    data class ImportFailed(val failure: TunnelImport.Failure, val detail: String?) : Message
    data class Deleted(val tunnel: String) : Message
    data class TunnelSaved(val tunnel: String, val warnings: List<TunnelImport.Warning>) : Message
    data object TooManyTunnels : Message
    data object TooManyRules : Message
    data class AccessPointsLearned(val ruleName: String, val count: Int) : Message
    data object RulesExported : Message
    data class RulesImported(val count: Int) : Message
    data object RulesBackupFailed : Message
    data class BackupExported(val tunnels: Int, val rules: Int) : Message
    data class BackupImported(val tunnels: Int, val rules: Int) : Message
    data class BackupFailed(val reason: BackupFailure, val detail: String = "") : Message
}

/** Why a full backup could not be exported or imported. */
enum class BackupFailure {
    NO_SCREEN_LOCK, NOT_A_BACKUP, NEWER_VERSION, INVALID_CONTENT, TOO_MANY_TUNNELS, TUNNEL_UNREADABLE, READ_WRITE,
    /** QR transfer: the scanned code is not the new phone's receive code. */
    NOT_A_RECEIVE_CODE,
    /** QR transfer: the data codes were encrypted for another receive code. */
    OTHER_RECEIVE_CODE,
    /** QR transfer: more data than [ch.wgautoswitch.android.store.TransferQr.MAX_FRAMES] codes. */
    TOO_LARGE_FOR_QR,
}

/**
 * Replaces `wgas check` of the Windows version (A12): shows every property of every
 * connected network, the matching rule and the verdict, and creates a trust rule with
 * one tap. Part of the Status tab.
 */
fun LazyListScope.networkSection(
    state: CurrentNetworkState,
    onSaveTrusted: (Rule) -> Unit,
    onGrantLocation: () -> Unit,
) {
    item(key = "net-title") { SectionTitle(stringResource(R.string.current_network_title)) }
    state.rulesError?.let { (code, path) ->
        item(key = "net-rules-error") { Hint(stringResource(R.string.rules_damaged, code, path), warn = true) }
    }
    val hasWifi = state.networks.any { it.verdict.iface.kind == Kind.WIFI }
    if (hasWifi && !state.locationGranted) {
        item(key = "net-location") {
            Hint(stringResource(R.string.hint_location), warn = true) {
                OutlinedButton(onClick = onGrantLocation) { Text(stringResource(R.string.action_grant_location)) }
            }
        }
    }
    if (hasWifi && !state.securityReadable) {
        item(key = "net-api") { Hint(stringResource(R.string.hint_security_api), warn = true) }
    }
    if (state.networks.isEmpty()) {
        item(key = "net-none") { Hint(stringResource(R.string.current_network_none), warn = false) }
    }
    items(state.networks, key = { "net-${it.verdict.iface.handle}" }) { item ->
        NetworkCard(item, state.tunnels, canSave = state.rulesError == null, onSaveTrusted = onSaveTrusted)
    }
}

@Composable
internal fun MessageHint(m: Message, onRemoveKeepalive: ((String) -> Unit)? = null) {
    val text = when (m) {
        is Message.Saved -> stringResource(R.string.saved_as_rule, m.ruleName)
        is Message.AccessPointAdded -> stringResource(R.string.access_point_added, m.ruleName)
        Message.SaveFailed -> stringResource(R.string.save_failed)
        is Message.Imported -> (listOf(stringResource(R.string.imported_tunnel, m.tunnel)) + m.warnings.map { warningText(it) })
            .joinToString("\n• ")
        is Message.ImportFailed -> listOfNotNull(stringResource(m.failure.label()), m.detail).joinToString(" – ")
        is Message.Deleted -> stringResource(R.string.deleted_tunnel, m.tunnel)
        is Message.TunnelSaved -> (listOf(stringResource(R.string.saved_tunnel, m.tunnel)) + m.warnings.map { warningText(it) })
            .joinToString("\n• ")
        Message.TooManyTunnels -> LocalResources.current.getQuantityString(
            R.plurals.error_too_many_tunnels,
            ch.wgautoswitch.decide.MAX_TUNNELS,
            ch.wgautoswitch.decide.MAX_TUNNELS,
        )
        Message.TooManyRules -> LocalResources.current.getQuantityString(
            R.plurals.error_too_many_rules,
            ch.wgautoswitch.decide.MAX_RULES,
            ch.wgautoswitch.decide.MAX_RULES,
        )
        is Message.AccessPointsLearned -> LocalResources.current.getQuantityString(
            R.plurals.access_points_learned,
            m.count,
            m.count,
            m.ruleName,
        )
        Message.RulesExported -> stringResource(R.string.rules_exported)
        is Message.RulesImported -> LocalResources.current.getQuantityString(
            R.plurals.rules_imported,
            m.count,
            m.count,
        )
        Message.RulesBackupFailed -> stringResource(R.string.rules_backup_failed)
        is Message.BackupExported -> stringResource(R.string.backup_exported, m.tunnels, m.rules)
        is Message.BackupImported -> stringResource(R.string.backup_imported, m.tunnels, m.rules)
        is Message.BackupFailed -> when (m.reason) {
            BackupFailure.NO_SCREEN_LOCK -> stringResource(R.string.backup_failed_no_screen_lock)
            BackupFailure.NOT_A_BACKUP -> stringResource(R.string.backup_failed_not_backup)
            BackupFailure.NEWER_VERSION -> stringResource(R.string.backup_failed_newer)
            BackupFailure.INVALID_CONTENT -> stringResource(R.string.backup_failed_invalid)
            BackupFailure.TOO_MANY_TUNNELS -> LocalResources.current.getQuantityString(
                R.plurals.error_too_many_tunnels,
                ch.wgautoswitch.decide.MAX_TUNNELS,
                ch.wgautoswitch.decide.MAX_TUNNELS,
            )
            BackupFailure.TUNNEL_UNREADABLE -> stringResource(R.string.backup_failed_tunnel_unreadable, m.detail)
            BackupFailure.READ_WRITE -> stringResource(R.string.backup_failed_io)
            BackupFailure.NOT_A_RECEIVE_CODE -> stringResource(R.string.transfer_failed_not_receive_code)
            BackupFailure.OTHER_RECEIVE_CODE -> stringResource(R.string.transfer_failed_other_receive_code)
            BackupFailure.TOO_LARGE_FOR_QR -> stringResource(R.string.transfer_failed_too_large)
        }
    }
    val warn = m is Message.SaveFailed || m is Message.ImportFailed || m is Message.RulesBackupFailed || m is Message.BackupFailed ||
        m is Message.TooManyTunnels || m is Message.TooManyRules ||
        (m is Message.Imported && m.warnings.isNotEmpty()) || (m is Message.TunnelSaved && m.warnings.isNotEmpty())
    val keepaliveTunnel = when (m) {
        is Message.Imported -> m.tunnel.takeIf { m.warnings.any { it is TunnelImport.Warning.KeepaliveSet } }
        is Message.TunnelSaved -> m.tunnel.takeIf { m.warnings.any { it is TunnelImport.Warning.KeepaliveSet } }
        else -> null
    }
    if (keepaliveTunnel != null && onRemoveKeepalive != null) {
        Hint(text, warn = warn) {
            OutlinedButton(onClick = { onRemoveKeepalive(keepaliveTunnel) }) {
                Text(stringResource(R.string.action_remove_keepalive))
            }
        }
    } else {
        Hint(text, warn = warn)
    }
}

@Composable
private fun warningText(w: TunnelImport.Warning): String {
    val res = LocalResources.current
    return when (w) {
        is TunnelImport.Warning.KeepaliveSet -> {
            val perHour = (3600 / w.seconds.coerceAtLeast(1)).coerceAtLeast(1)
            res.getQuantityString(R.plurals.warn_keepalive, perHour, w.seconds, perHour)
        }
        is TunnelImport.Warning.EndpointIsHostname -> stringResource(R.string.warn_hostname, w.host)
        is TunnelImport.Warning.NotFullTunnel -> stringResource(R.string.warn_not_full_tunnel)
        is TunnelImport.Warning.ExcludedApps -> res.getQuantityString(R.plurals.warn_excluded_apps, w.count, w.count)
        is TunnelImport.Warning.IncludedApps -> res.getQuantityString(R.plurals.warn_included_apps, w.count, w.count)
        TunnelImport.Warning.NoDns -> stringResource(R.string.warn_no_dns)
    }
}

@Composable
private fun NetworkCard(item: NetworkItem, tunnels: Set<String>, canSave: Boolean, onSaveTrusted: (Rule) -> Unit) {
    val v = item.verdict
    val f = v.iface
    val sc = WgasTheme.state
    val unknown = stringResource(R.string.value_unknown)
    val hidden = stringResource(R.string.value_hidden)
    // Details folded by default: the verdict and the matching rule say what matters
    var open by rememberSaveable(f.handle) { mutableStateOf(false) }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(f.ssid, stringResource(f.kind.label())).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { open = !open }) {
                    Text(stringResource(if (open) R.string.action_less else R.string.action_details))
                }
            }

            // One quiet line instead of a chip and a rule row: the status card above already
            // shows the state; here only what this network gets and why. Dot in the fixed state colour.
            val want = v.wantTunnel
            val (text, dot) = when {
                !f.carriesTraffic -> stringResource(R.string.internet_backup) to sc.offDot
                v.trusted -> stringResource(R.string.verdict_trusted) to sc.offDot
                want != null && want in tunnels -> stringResource(R.string.verdict_untrusted, want) to sc.on
                else -> stringResource(R.string.verdict_untrusted_no_tunnel) to sc.block
            }
            val rule = v.rule?.let { stringResource(R.string.network_rule_short, it) } ?: stringResource(R.string.value_no_rule)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(end = 10.dp)) {
                Box(Modifier.padding(top = 6.dp).size(9.dp).background(dot, CircleShape))
                Text("$text · $rule", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (open) {
                if (f.kind == Kind.WIFI) {
                    Property(stringResource(R.string.label_ssid), f.ssid ?: hidden)
                    Property(stringResource(R.string.label_bssid), f.bssid?.toString() ?: hidden)
                    Property(stringResource(R.string.label_security), f.security?.let { stringResource(it.label()) } ?: unknown)
                }
                Property(stringResource(R.string.label_gateway), f.gatewayIp ?: unknown)
                Property(stringResource(R.string.label_dns), f.dnsDomains.joinToString(", ").ifEmpty { unknown })
                Property(stringResource(R.string.label_dhcp), f.dhcpServer ?: unknown)
                Property(
                    stringResource(R.string.label_internet),
                    stringResource(
                        when {
                            f.captive && !f.validated -> R.string.internet_captive
                            f.validated -> R.string.internet_validated
                            else -> R.string.internet_not_validated
                        },
                    ),
                )
            }
            if (f.metered && f.kind == Kind.WIFI) {
                Text(stringResource(R.string.metered_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (!v.trusted) {
                when (val s = item.suggestion) {
                    is Suggestion.Ok -> Button(onClick = { onSaveTrusted(s.rule) }, enabled = canSave) {
                        Text(stringResource(R.string.action_save_trusted))
                    }
                    is Suggestion.AddAccessPoint -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.hint_new_access_point, s.rule.name),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = { onSaveTrusted(s.rule) }, enabled = canSave) {
                            Text(stringResource(R.string.action_add_access_point, s.rule.name))
                        }
                    }
                    is Suggestion.NotPossible -> Text(
                        stringResource(s.why.label()),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
internal fun Property(label: String, value: String) = LabelValue(label, value)

@Composable
internal fun Chip(text: String, bg: Color, fg: Color) {
    Text(
        text,
        color = fg,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier
            .background(bg, MaterialTheme.shapes.small)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
internal fun Hint(text: String, warn: Boolean, action: (@Composable () -> Unit)? = null) {
    val sc = WgasTheme.state
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (warn) sc.warnSurface else MaterialTheme.colorScheme.surface,
            contentColor = if (warn) sc.warnOnSurface else MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            action?.invoke()
        }
    }
}
