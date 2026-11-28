package ch.wgautoswitch.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ch.wgautoswitch.android.R
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.ui.theme.ThemeMode
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Target
import java.text.DateFormat
import java.util.Date

/** Why Wi-Fi rules cannot work for the background service right now. */
enum class LocationHint { NEED_ALWAYS, LOCATION_OFF }

/** User actions of the status section; MainActivity turns them into service commands. */
interface StatusActions {
    fun fixLocation(hint: LocationHint)
    fun start()
    fun stop()
    fun pause(minutes: Int)
    fun resume()
    fun manual(on: Boolean)
    fun portalLogin()
}

/** Status block in the fixed state colours (design "A · Clear") plus the actions that fit. */
fun LazyListScope.statusSection(s: Engine.Snapshot?, hasTunnel: Boolean, locationHint: LocationHint?, actions: StatusActions) {
    item(key = "status") {
        val sc = WgasTheme.state
        val res = LocalResources.current
        val (bg, fg) = when (s?.current) {
            null, Target.OFF -> sc.offSurface to sc.offOnSurface
            Target.BLOCK -> sc.block to sc.onBlock
            Target.ON -> sc.on to sc.onOn
        }
        Card(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stateTitleText(s), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    if (s == null) stringResource(R.string.status_not_running_hint) else stringResource(causeText(s.cause)),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (s?.strict == true) Text(stringResource(R.string.status_strict), style = MaterialTheme.typography.bodyMedium)
                s?.lastError?.let { Text(stringResource(it.label()), style = MaterialTheme.typography.bodyMedium) }
                s?.pausedForMs?.let {
                    val min = ((it + 59_999) / 60_000).toInt()
                    Text(res.getQuantityString(R.plurals.status_paused_for, min, min), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    if (locationHint != null) {
        item(key = "status-location") {
            val (text, button) = when (locationHint) {
                LocationHint.NEED_ALWAYS -> R.string.hint_background_location to R.string.action_allow_always
                LocationHint.LOCATION_OFF -> R.string.hint_location_off to R.string.action_location_settings
            }
            Hint(stringResource(text), warn = true) {
                OutlinedButton(onClick = { actions.fixLocation(locationHint) }) { Text(stringResource(button)) }
            }
        }
    }
    item(key = "status-actions") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                s == null -> {
                    Button(onClick = actions::start, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.action_start))
                    }
                    if (!hasTunnel) Hint(stringResource(R.string.hint_no_tunnel), warn = true)
                }
                else -> {
                    if (s.captive && !s.portalLoginActive && !s.strict) {
                        Button(onClick = actions::portalLogin, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.action_portal_login))
                        }
                    }
                    if (!s.strict) {
                        if (s.pausedForMs != null) {
                            Button(onClick = actions::resume, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.action_resume))
                            }
                        } else {
                            Text(stringResource(R.string.pause_label), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                for ((m, label) in listOf(15 to R.string.pause_15min, 60 to R.string.pause_1h, 480 to R.string.pause_8h)) {
                                    OutlinedButton(onClick = { actions.pause(m) }, modifier = Modifier.weight(1f)) {
                                        Text(stringResource(label))
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (s.current == Target.OFF) {
                            OutlinedButton(onClick = { actions.manual(true) }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.action_manual_on))
                            }
                        } else if (!s.strict) {
                            OutlinedButton(onClick = { actions.manual(false) }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.action_manual_off))
                            }
                        }
                        TextButton(onClick = actions::stop, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_stop))
                        }
                    }
                }
            }
        }
    }
}

interface TunnelActions {
    fun importFile()
    fun importClipboard()
    fun makeDefault(name: String)
    fun delete(name: String)
}

fun LazyListScope.tunnelSection(names: Set<String>, defaultTunnel: String?, actions: TunnelActions) {
    item(key = "tunnels-title") { SectionTitle(stringResource(R.string.tunnels_title)) }
    items(names.toList(), key = { "tunnel-$it" }) { name ->
        Card(
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 10.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f).padding(top = 10.dp)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (name == defaultTunnel) {
                        Text(stringResource(R.string.tunnel_default), color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (name != defaultTunnel) {
                    TextButton(onClick = { actions.makeDefault(name) }) { Text(stringResource(R.string.action_make_default)) }
                }
                TextButton(onClick = { actions.delete(name) }) { Text(stringResource(R.string.action_delete)) }
            }
        }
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

/** Light / dark / follow the system. The selected choice is a filled button. */
fun LazyListScope.appearanceSection(mode: ThemeMode, onChange: (ThemeMode) -> Unit) {
    item(key = "appearance-title") { SectionTitle(stringResource(R.string.appearance_title)) }
    item(key = "appearance") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for ((m, label) in listOf(
                ThemeMode.SYSTEM to R.string.theme_system,
                ThemeMode.LIGHT to R.string.theme_light,
                ThemeMode.DARK to R.string.theme_dark,
            )) {
                if (m == mode) {
                    Button(onClick = { onChange(m) }, modifier = Modifier.weight(1f)) { Text(stringResource(label)) }
                } else {
                    OutlinedButton(onClick = { onChange(m) }, modifier = Modifier.weight(1f)) { Text(stringResource(label)) }
                }
            }
        }
    }
}

/** Ring log, newest first (A10). */
fun LazyListScope.logSection(entries: List<EventLog.Entry>) {
    item(key = "log-title") { SectionTitle(stringResource(R.string.log_title)) }
    if (entries.isEmpty()) {
        item(key = "log-empty") { Hint(stringResource(R.string.log_empty), warn = false) }
    }
    items(entries.asReversed()) { e ->
        val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.atMillis))
        val text = when (e) {
            is EventLog.Entry.State -> {
                val state = when (e.target) {
                    Target.OFF -> stringResource(R.string.status_title_off)
                    Target.BLOCK -> stringResource(R.string.status_title_block)
                    Target.ON -> stringResource(R.string.status_title_on, e.tunnel.orEmpty())
                }
                "$state · ${stringResource(causeText(e.cause))}"
            }
            is EventLog.Entry.Error -> listOfNotNull(stringResource(e.code.label()), e.detail).joinToString(" – ")
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(time, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (e is EventLog.Entry.Error) WgasTheme.state.warnOnSurface else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp),
    )
}

/** Composable twin of Context.stateTitle(), reading through stringResource. */
@Composable
private fun stateTitleText(s: Engine.Snapshot?): String = when (s?.current) {
    null -> stringResource(R.string.status_title_not_running)
    Target.OFF -> stringResource(R.string.status_title_off)
    Target.BLOCK -> stringResource(R.string.status_title_block)
    Target.ON -> stringResource(R.string.status_title_on, s.tunnel.orEmpty())
}
