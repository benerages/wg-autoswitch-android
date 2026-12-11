package ch.wgautoswitch.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.MAX_RULES
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Target
import ch.wgautoswitch.decide.TlsPin
import ch.wgautoswitch.decide.ruleStrongEnough

interface RuleActions {
    fun moveRule(name: String, delta: Int)
    fun deleteRule(name: String)
    fun editRule(name: String)
    fun newRule()
    fun startLearning(name: String)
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
    afterTitle: LazyListScope.() -> Unit = {},
) {
    item(key = "rules-title") { SectionTitle(stringResource(R.string.rules_title)) }
    afterTitle()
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
    // The rules and the fixed last entry form one chain (checked top to bottom): a line in the
    // left gutter links the numbered markers, so the order is visible, not just described.
    // Key by rule name (deduplicated defensively for hand-edited files) so moving a rule keeps identity.
    val seenNames = HashMap<String, Int>(rules.size)
    val keyedRules = rules.map { r ->
        val occ = seenNames[r.name] ?: 0
        seenNames[r.name] = occ + 1
        val key = if (occ == 0) "rule-${r.name}" else "rule-${r.name}#$occ"
        key to r
    }
    itemsIndexed(keyedRules, key = { _, (k, _) -> k }) { i, (_, r) ->
        ChainStep(
            first = i == 0,
            last = false,
            marker = { NumberMarker(i + 1) },
            modifier = Modifier.animateItem(),
        ) {
            RuleCard(r, isFirst = i == 0, isLast = i == rules.lastIndex, editable = damaged == null, actions = actions)
        }
    }
    item(key = "rules-rest") {
        val sc = WgasTheme.state
        val dot = if (defaultTunnel != null) sc.on else sc.block
        ChainStep(first = rules.isEmpty(), last = true, marker = { EndMarker(dot) }) {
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
                        VerdictLabel(stringResource(R.string.verdict_untrusted, defaultTunnel), Target.ON)
                    } else {
                        VerdictLabel(stringResource(R.string.verdict_untrusted_no_tunnel), Target.BLOCK)
                    }
                }
            }
        }
    }
    // Below the chain: a new rule is appended after the last rule, before "all other networks"
    if (damaged == null && rules.size < MAX_RULES) {
        item(key = "rules-new") {
            OutlinedButton(onClick = actions::newRule, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_new_rule))
            }
        }
    }
}

/** Gutter width, top of the marker (level with the card title) and the list's item spacing. */
private val GUTTER = 36.dp
private val MARKER_TOP = 16.dp
private val MARKER = 26.dp
private val ITEM_GAP = 12.dp

/**
 * One link of the chain: marker in the left gutter, card beside it. The line runs from the
 * previous item (across the list's gap) through the marker to the next item.
 */
@Composable
private fun ChainStep(
    first: Boolean,
    last: Boolean,
    marker: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val line = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.fillMaxWidth().drawBehind {
            val x = GUTTER.toPx() / 2
            val centre = (MARKER_TOP + MARKER / 2).toPx()
            val top = if (first) centre else -ITEM_GAP.toPx()
            val bottom = if (last) centre else size.height
            if (bottom > top) drawLine(line, Offset(x, top), Offset(x, bottom), strokeWidth = 2.dp.toPx())
        },
    ) {
        Box(Modifier.width(GUTTER).padding(top = MARKER_TOP), contentAlignment = Alignment.TopCenter) { marker() }
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun NumberMarker(n: Int) {
    val sc = WgasTheme.state
    Box(
        Modifier.sizeIn(minWidth = MARKER, minHeight = MARKER).background(sc.offSurface, CircleShape).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("$n", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = sc.offOnSurface)
    }
}

/** End of the chain: a dot in the colour of what every other network gets. */
@Composable
private fun EndMarker(colour: Color) {
    Box(Modifier.size(MARKER), contentAlignment = Alignment.Center) {
        Box(Modifier.size(14.dp).background(colour, CircleShape))
    }
}

@Composable
private fun RuleCard(r: Rule, isFirst: Boolean, isLast: Boolean, editable: Boolean, actions: RuleActions) {
    var confirmDelete by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val sc = WgasTheme.state
    val unknown = stringResource(R.string.value_unknown)

    // The whole card opens the editor; the ⋮ menu keeps the rarer actions (order, learn, delete)
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = editable, onClickLabel = stringResource(R.string.action_edit)) { actions.editRule(r.name) },
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${r.name} · ${stringResource(r.kind.label())}",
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
                                onClick = {
                                    menuOpen = false
                                    actions.editRule(r.name)
                                },
                            )
                            if (r.kind == Kind.WIFI && r.tunnel == null && r.ssid != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_learn_aps)) },
                                    onClick = {
                                        menuOpen = false
                                        actions.startLearning(r.name)
                                    },
                                )
                            }
                            if (!isFirst) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_move_up)) },
                                    onClick = {
                                        menuOpen = false
                                        actions.moveRule(r.name, -1)
                                    },
                                )
                            }
                            if (!isLast) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_move_down)) },
                                    onClick = {
                                        menuOpen = false
                                        actions.moveRule(r.name, +1)
                                    },
                                )
                            }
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
            }
            if (r.tunnel == null) {
                VerdictLabel(stringResource(R.string.verdict_trusted), Target.OFF, trusted = true)
            } else {
                VerdictLabel(stringResource(R.string.rule_uses_tunnel, r.tunnel.orEmpty()), Target.ON)
            }
            r.ssid?.let { Property(stringResource(R.string.label_ssid), it) }
            if (r.bssids.isNotEmpty()) {
                Property(stringResource(R.string.label_bssid), r.bssids.map { bssidText(it) }.joinToString("\n"))
            }
            r.security?.let { Property(stringResource(R.string.label_security), stringResource(it.label())) }
            r.dnsSuffix?.let { Property(stringResource(R.string.label_dns), it) }
            r.gatewayIp?.let { Property(stringResource(R.string.label_gateway), it) }
            r.dhcpServer?.let { Property(stringResource(R.string.label_dhcp), it) }
            r.tlsPin?.let {
                val display = TlsPin.parse(it)?.let { p -> "${p.endpoint()} · ${p.shortFingerprint()}" } ?: it.ifEmpty { unknown }
                Property(stringResource(R.string.label_tls_pin), display)
            }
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
                    actions.deleteRule(r.name)
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * What a rule does, as a quiet label: the status card's shield shape and a short text. A
 * coloured pill looked like a button and drew more attention than the rule's name.
 */
@Composable
private fun VerdictLabel(text: String, target: Target, trusted: Boolean = false) {
    val sc = WgasTheme.state
    val colour = when (target) {
        Target.ON -> sc.on
        Target.BLOCK -> sc.block
        Target.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StateShield(target, colour, MaterialTheme.colorScheme.surface, Modifier.size(18.dp), trusted = trusted)
        Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

/** A full BSSID as is; a prefix with its open blocks shown as "xx", so it does not look cut off. */
@Composable
internal fun bssidText(b: Mac): String {
    if (!b.isPrefix) return b.toString()
    val pattern = b.toString() + ":xx".repeat(6 - b.size)
    return stringResource(if (b.size == 5) R.string.bssid_prefix_bands else R.string.bssid_prefix, pattern)
}
