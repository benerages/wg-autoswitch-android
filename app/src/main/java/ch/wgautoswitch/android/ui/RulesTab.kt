package ch.wgautoswitch.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.MAX_RULES
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.ruleStrongEnough

interface RuleActions {
    fun moveRule(index: Int, delta: Int)
    fun deleteRule(index: Int)
    fun editRule(index: Int)
    fun newRule()
}

/**
 * Ordered rule list (A12): checked from top to bottom, the first match wins. A fixed last
 * entry shows what happens to every other network.
 */
fun LazyListScope.rulesTab(
    rules: List<Rule>,
    defaultTunnel: String?,
    damaged: Pair<String, String>?,
    actions: RuleActions,
) {
    item(key = "rules-title") { SectionTitle(stringResource(R.string.rules_title)) }
    item(key = "rules-hint") {
        Text(
            stringResource(R.string.rules_order_hint),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    damaged?.let { (code, path) ->
        item(key = "rules-damaged") { Hint(stringResource(R.string.rules_damaged, code, path), warn = true) }
    }
    if (rules.isEmpty() && damaged == null) {
        item(key = "rules-empty") { Hint(stringResource(R.string.rules_empty), warn = false) }
    }
    itemsIndexed(rules, key = { _, r -> "rule-${r.name}" }) { i, r ->
        RuleCard(i, r, isFirst = i == 0, isLast = i == rules.lastIndex, editable = damaged == null, actions = actions)
    }
    if (damaged == null && rules.size < MAX_RULES) {
        item(key = "rules-new") {
            OutlinedButton(onClick = actions::newRule, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_new_rule))
            }
        }
    }
    item(key = "rules-rest") {
        val sc = WgasTheme.state
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.rules_rest_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.rules_rest_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (defaultTunnel != null) {
                    Chip(stringResource(R.string.verdict_untrusted, defaultTunnel), sc.on, sc.onOn)
                } else {
                    Chip(stringResource(R.string.verdict_untrusted_no_tunnel), sc.block, sc.onBlock)
                }
            }
        }
    }
}

@Composable
private fun RuleCard(index: Int, r: Rule, isFirst: Boolean, isLast: Boolean, editable: Boolean, actions: RuleActions) {
    var confirmDelete by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val sc = WgasTheme.state
    val unknown = stringResource(R.string.value_unknown)

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${index + 1}. ${r.name} · ${stringResource(r.kind.label())}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (editable) {
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(MORE_VERT, contentDescription = stringResource(R.string.action_more, r.name))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_edit)) },
                                onClick = { menuOpen = false; actions.editRule(index) },
                            )
                            if (!isFirst) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_move_up)) },
                                    onClick = { menuOpen = false; actions.moveRule(index, -1) },
                                )
                            }
                            if (!isLast) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_move_down)) },
                                    onClick = { menuOpen = false; actions.moveRule(index, +1) },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_delete_ellipsis), color = sc.warnOnSurface) },
                                onClick = { menuOpen = false; confirmDelete = true },
                            )
                        }
                    }
                }
            }
            if (r.tunnel == null) {
                Chip(stringResource(R.string.verdict_trusted), sc.offSurface, sc.offOnSurface)
            } else {
                Chip(stringResource(R.string.rule_uses_tunnel, r.tunnel.orEmpty()), sc.on, sc.onOn)
            }
            r.ssid?.let { Property(stringResource(R.string.label_ssid), it) }
            if (r.bssids.isNotEmpty()) {
                Property(stringResource(R.string.label_bssid), r.bssids.map { bssidText(it) }.joinToString("\n"))
            }
            r.security?.let { Property(stringResource(R.string.label_security), stringResource(it.label())) }
            r.dnsSuffix?.let { Property(stringResource(R.string.label_dns), it) }
            r.gatewayIp?.let { Property(stringResource(R.string.label_gateway), it) }
            r.dhcpServer?.let { Property(stringResource(R.string.label_dhcp), it) }
            r.tlsPin?.let { Property(stringResource(R.string.label_tls_pin), it.ifEmpty { unknown }) }
            if (!ruleStrongEnough(r)) {
                Text(stringResource(R.string.rule_too_weak), color = sc.warnOnSurface, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.confirm_delete_rule_title, r.name)) },
            text = { DialogText(stringResource(R.string.confirm_delete_rule_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.deleteRule(index)
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** A full BSSID as is; a prefix with its open blocks shown as "xx", so it does not look cut off. */
@Composable
private fun bssidText(b: Mac): String {
    if (!b.isPrefix) return b.toString()
    val pattern = b.toString() + ":xx".repeat(6 - b.size)
    return stringResource(if (b.size == 5) R.string.bssid_prefix_bands else R.string.bssid_prefix, pattern)
}
